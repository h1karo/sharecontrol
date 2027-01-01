#!/usr/bin/env node

import { execFileSync, spawn, spawnSync } from 'node:child_process';
import { appendFile, copyFile, mkdtemp, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { paperSignals, supervisePaper } from './paper-process.mjs';
import { tmpdir } from 'node:os';
import { basename, join, resolve } from 'node:path';
import { parseArgs } from 'node:util';
import { checkPackagedConfiguration } from './configuration.mjs';
import { readAdapters } from './adapters.mjs';
import { getFloorJar, getPaperJar, minecraftVersionPattern, releaseBuilds, sha256, verifyServerJar } from './paper-server.mjs';
import { javaRuntimeFeature } from './java-runtime-version.mjs';

const pluginVersionPattern = /^(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)(?:-[0-9A-Za-z.-]+)?$/;

async function paperApiFloor() {
    const catalog = await readFile(new URL('../../gradle/libs.versions.toml', import.meta.url), 'utf8');
    const apiVersion = catalog.match(/^[ \t]*paper[ \t]*=[ \t]*"(\d+(?:\.\d+){1,2})\.build\.[1-9]\d*-stable"[ \t]*(?:#.*)?$/m)?.[1];
    if (!apiVersion || !minecraftVersionPattern.test(apiVersion)) {
        throw new Error('Expected a pinned stable Paper API version in gradle/libs.versions.toml');
    }
    return apiVersion;
}

function supportsApiVersion(minecraft, apiVersion) {
    const [major, minor, patch = '0'] = minecraft.split('.');
    const runtime = [major, minor, patch].map(BigInt);
    const [apiMajor, apiMinor, apiPatch = '0'] = apiVersion.split('.');
    const floor = [apiMajor, apiMinor, apiPatch].map(BigInt);
    for (let i = 0; i < floor.length; i++) {
        if (runtime[i] !== floor[i]) return runtime[i] > floor[i];
    }
    return true;
}

function checkJavaVersion(java) {
    const result = spawnSync('java', ['-XshowSettings:properties', '-version'], { encoding: 'utf8', windowsHide: true, timeout: 10_000, killSignal: 'SIGKILL' });
    const output = `${result.stdout ?? ''}${result.stderr ?? ''}`;
    if (result.error || result.status !== 0 || output.match(/version "(\d+)/i)?.[1] !== String(java)) {
        throw new Error(`Paper check requires JDK ${java}. Selected Java reported:\n${output.trim() || result.error?.message}`);
    }
    const runtime = output.match(/^\s*java\.runtime\.version\s*=\s*(\S+)\s*$/m)?.[1];
    if (!runtime) {
        throw new Error(`Could not identify the exact Java runtime version:\n${output.trim()}`);
    }
    if (javaRuntimeFeature(runtime) !== java) {
        throw new Error(`Could not identify a valid Java runtime version:\n${output.trim()}`);
    }
    console.log(`Java runtime: ${runtime}`);
    return runtime;
}

async function checkPluginJar(pluginJar, version, apiVersion, scratch) {
    const entries = new Set(execFileSync('jar', ['tf', pluginJar], { encoding: 'utf8' }).split(/\r?\n/));
    for (const entry of ['plugin.yml', 'config.yml', 'com/google/inject/Guice.class', 'ru/h1karo/sharecontrol/paper/ShareControlPlugin.class', 'kotlin/jvm/internal/Intrinsics.class']) {
        if (!entries.has(entry)) throw new Error(`Plugin JAR is missing ${entry}`);
    }

    execFileSync('jar', ['xf', pluginJar, 'plugin.yml', 'config.yml'], { cwd: scratch });
    const config = await readFile(join(scratch, 'config.yml'), 'utf8');
    checkPackagedConfiguration(config);
    const descriptor = await readFile(join(scratch, 'plugin.yml'), 'utf8');
    const fields = {
        name: descriptor.match(/^name:\s*([^\s#]+)\s*$/m)?.[1],
        version: descriptor.match(/^version:\s*(['"])([^'"\r\n]+)\1\s*$/m)?.[2],
        main: descriptor.match(/^main:\s*([^\s#]+)\s*$/m)?.[1],
        apiVersion: descriptor.match(/^api-version:\s*(['"]?)([^'"\s#]+)\1\s*$/m)?.[2],
    };
    if (fields.name !== 'ShareControl' || fields.version !== version ||
        fields.main !== 'ru.h1karo.sharecontrol.paper.ShareControlPlugin' || fields.apiVersion !== apiVersion) {
        throw new Error(`Unexpected plugin.yml contents for ShareControl ${version}, Paper API ${apiVersion}: ${JSON.stringify(fields)}`);
    }
    const digest = await sha256(pluginJar);
    console.log(`Plugin descriptor: ShareControl ${version}, Paper API ${fields.apiVersion}, Kotlin runtime present`);
    console.log(`Plugin SHA-256: ${digest}`);
    return digest;
}

async function exercisePaper(serverJar, directory, version, build, javaRuntime) {
    const child = spawn('java', ['-Xms256M', '-Xmx1G', '-jar', serverJar, '--nogui'], {
        cwd: directory, stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true,
    });
    await supervisePaper(child, paperSignals(version, build, javaRuntime));
}

async function checkOnMinecraft(build, directory, pluginJar, pluginDigest, version, javaRuntime) {
    const serverJar = join(directory, 'paper.jar');
    const { minecraft } = build;
    console.log(`Paper ${build.minecraft}-${build.id} (STABLE), server SHA-256: ${build.sha256}`);

    const serverDirectory = join(directory, 'server');
    const pluginDirectory = join(serverDirectory, 'plugins');
    await mkdir(pluginDirectory, { recursive: true });
    const installedPlugin = join(pluginDirectory, basename(pluginJar));
    await copyFile(pluginJar, installedPlugin);
    if (await sha256(installedPlugin) !== pluginDigest) throw new Error('Installed plugin copy differs from the verified JAR');
    await writeFile(join(serverDirectory, 'eula.txt'), 'eula=true\n');
    await writeFile(join(serverDirectory, 'server.properties'), [
        'server-ip=127.0.0.1', 'server-port=0', 'online-mode=false', 'enable-rcon=false',
        'enable-query=false', 'max-players=1', 'level-name=world', '',
    ].join('\n'));

    await exercisePaper(serverJar, serverDirectory, version, build, javaRuntime);
    if (await sha256(pluginJar) !== pluginDigest) throw new Error('The plugin JAR changed during Paper verification');
    await verifyServerJar(serverJar, build);
    console.log(`Paper ${minecraft}-${build.id} enabled and disabled ShareControl ${version}, then exited with status 0`);
    console.log(`Verified plugin SHA-256: ${pluginDigest}`);
    if (await sha256(installedPlugin) !== pluginDigest) throw new Error('Installed plugin changed during verification');
}

async function selectInputs(cacheDirectory) {
    const { positionals, values } = parseArgs({
        options: {
            minecraft: { type: 'string' },
            'cache-dir': { type: 'string' },
        },
        allowPositionals: true,
    });
    const [jarArgument, version, cachedJar] = positionals;
    if (!jarArgument || !version || !pluginVersionPattern.test(version) || positionals.length > 3 ||
        values.minecraft === '' || values['cache-dir'] === '' || cachedJar === '') {
        throw new Error('Usage: node scripts/release/check-paper.mjs <plugin-jar> <plugin-version> [paper-server-jar] [--minecraft <version>] [--cache-dir <dir>]');
    }
    const [adapters, apiVersion] = await Promise.all([readAdapters(), paperApiFloor()]);
    const paper = adapters.find(adapter => adapter.id === 'paper');
    if (!paper) throw new Error('Paper adapter is missing from platforms/adapters.json');
    const minecraftVersions = values.minecraft ? [values.minecraft] : paper.versions;
    if (cachedJar && minecraftVersions.length !== 1) {
        throw new Error('Specify --minecraft when using a cached Paper JAR with multiple supported versions');
    }
    for (const minecraft of minecraftVersions) {
        if (!paper.versions.includes(minecraft)) throw new Error(`Paper does not support Minecraft ${minecraft} in platforms/adapters.json`);
        if (!supportsApiVersion(minecraft, apiVersion)) {
            throw new Error(`Minecraft ${minecraft} is below the plugin Paper API floor ${apiVersion}`);
        }
    }
    const pluginJar = resolve(jarArgument);
    const options = {
        cacheDirectory: values['cache-dir'] ?? cacheDirectory,
        cachedJar: cachedJar ? resolve(cachedJar) : undefined,
    };
    return { pluginJar, version, apiVersion, minecraftVersions, options, java: paper.java };
}

async function verifyBuilds(temporary, selection, pluginDigest) {
    const { pluginJar, version, minecraftVersions, javaRuntime, options, mode } = selection;
    const testedEnvironments = [];
    const servers = [];
    for (const minecraft of minecraftVersions) {
        const directory = join(temporary, minecraft);
        await mkdir(directory);
        const latest = await getPaperJar(minecraft, join(directory, 'paper.jar'), options);
        const builds = mode === 'release' ? releaseBuilds(latest) : [latest];
        for (const build of builds) {
            const target = build === latest ? directory : join(temporary, `${minecraft}-floor`);
            if (build !== latest) {
                await mkdir(target);
                await getFloorJar(join(target, 'paper.jar'));
            }
            await checkOnMinecraft(build, target, pluginJar, pluginDigest, version, javaRuntime);
            servers.push({ minecraft, id: build.id, sha256: build.sha256, latest: build === latest });
            testedEnvironments.push({
                minecraftVersion: minecraft,
                platform: { type: 'paper', version: String(build.id) },
                javaRuntime,
            });
        }
    }
    return { servers, testedEnvironments };
}

async function writeEvidence(selection, pluginDigest, { servers, testedEnvironments }) {
    const { pluginJar, version, evidenceOutput, digestOutput, candidateSource } = selection;
    if (evidenceOutput) {
        await writeFile(evidenceOutput, `${JSON.stringify({
            file: basename(pluginJar),
            sha256: pluginDigest,
            version,
            testedEnvironments, servers,
            source: candidateSource ? JSON.parse(candidateSource) : undefined,
        }, null, 2)}\n`);
    }
    if (digestOutput) {
        await appendFile(digestOutput, `sha256=${pluginDigest}\n`);
    }
}

async function run() {
    const evidenceOutput = process.env.SHARECONTROL_EVIDENCE_OUTPUT;
    const inputs = await selectInputs(process.env.SHARECONTROL_SERVER_CACHE);
    const { pluginJar, version, apiVersion } = inputs;
    if (evidenceOutput) await rm(evidenceOutput, { force: true });
    const javaRuntime = checkJavaVersion(inputs.java);
    const selection = {
        ...inputs,
        mode: evidenceOutput ? 'release' : 'development',
        evidenceOutput,
        digestOutput: process.env.SHARECONTROL_DIGEST_OUTPUT,
        candidateSource: process.env.CANDIDATE_SOURCE,
        javaRuntime,
    };
    const temporary = await mkdtemp(join(tmpdir(), 'sharecontrol-paper-check-'));
    try {
        const descriptorDirectory = join(temporary, 'descriptor');
        await mkdir(descriptorDirectory);
        const pluginDigest = await checkPluginJar(pluginJar, version, apiVersion, descriptorDirectory);
        const results = await verifyBuilds(temporary, selection, pluginDigest);
        await writeEvidence(selection, pluginDigest, results);
    } finally {
        await rm(temporary, { recursive: true, force: true });
    }
}

run().catch((error) => {
    console.error(`Paper verification failed: ${error.message}`);
    process.exitCode = 1;
});
