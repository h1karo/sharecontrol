#!/usr/bin/env node

import { execFileSync, spawn, spawnSync } from 'node:child_process';
import { appendFile, copyFile, mkdtemp, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { once } from 'node:events';
import { createInterface } from 'node:readline';
import { tmpdir } from 'node:os';
import { basename, join, resolve } from 'node:path';
import { parseArgs } from 'node:util';
import { checkPackagedConfiguration } from './configuration.mjs';
import { readAdapters } from './adapters.mjs';
import { getFloorJar, getPaperJar, minecraftVersionPattern, paperRuntime, releaseBuilds, sha256, verifyServerJar } from './paper-server.mjs';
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
    const result = spawnSync('java', ['-XshowSettings:properties', '-version'], { encoding: 'utf8', windowsHide: true });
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
    let runtimeSeen = false;
    let buildSeen = false;
    let enabled = false;
    let stopRequested = false;
    let disabled = false;
    let failure;

    function observe(line) {
        console.log(line);
        if (/\bERROR\b.*ShareControl|Error occurred while (?:enabling|disabling) ShareControl|Exception in thread "sharecontrol-/i.test(line)) {
            failure ??= line;
        }
        const runtime = paperRuntime(line);
        if (runtime) {
            if (runtime !== javaRuntime) failure ??= `Expected Java ${javaRuntime}, observed ${runtime}`;
            runtimeSeen = true;
        }
        const startup = line.match(/\[bootstrap\] Loading Paper (\S+) .* for Minecraft (\S+)\s*$/);
        if (startup) {
            if (startup[1].startsWith(`${build.minecraft}-${build.id}-`) && startup[2] === build.minecraft) {
                buildSeen = true;
            } else {
                failure ??= `Expected Paper ${build.minecraft}-${build.id}, observed: ${startup[0]}`;
            }
        }
        if (line.trimEnd().endsWith(`[ShareControl] Enabling ShareControl v${version}`)) enabled = true;
        if (line.trimEnd().endsWith(`[ShareControl] Disabling ShareControl v${version}`)) {
            if (!stopRequested || disabled) failure ??= 'ShareControl disabled outside the requested shutdown';
            disabled = true;
        }
        if (!stopRequested && /\bDone \(/.test(line)) {
            if (!runtimeSeen || !buildSeen || !enabled) failure ??= 'Missing expected Java runtime, Paper build or plugin';
            stopRequested = true;
            child.stdin.write('stop\n');
        }
    }

    for (const stream of [child.stdout, child.stderr]) {
        createInterface({ input: stream, crlfDelay: Infinity }).on('line', observe);
    }
    child.stdin.on('error', error => { failure ??= error.message; });
    const watchdog = setTimeout(() => {
        failure ??= 'Paper did not complete startup and shutdown within four minutes';
        child.kill('SIGKILL');
    }, 240_000);
    try {
        const [code, signal] = await once(child, 'close');
        if (failure) throw new Error(failure);
        if (!stopRequested || !disabled || code !== 0 || signal !== null) {
            throw new Error(`Paper startup/shutdown incomplete (stop requested: ${stopRequested}, plugin disabled: ${disabled}, exit: ${code}, signal: ${signal})`);
        }
    } finally {
        clearTimeout(watchdog);
    }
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

async function run() {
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
    if (process.env.SHARECONTROL_EVIDENCE_OUTPUT) {
        await rm(process.env.SHARECONTROL_EVIDENCE_OUTPUT, { force: true });
    }
    const javaRuntime = checkJavaVersion(paper.java);
    const pluginJar = resolve(jarArgument);
    const options = {
        cacheDirectory: values['cache-dir'] ?? process.env.SHARECONTROL_SERVER_CACHE,
        cachedJar: cachedJar ? resolve(cachedJar) : undefined,
    };
    const temporary = await mkdtemp(join(tmpdir(), 'sharecontrol-paper-check-'));
    try {
        const descriptorDirectory = join(temporary, 'descriptor');
        await mkdir(descriptorDirectory);
        const pluginDigest = await checkPluginJar(pluginJar, version, apiVersion, descriptorDirectory);
        const testedEnvironments = [];
        const servers = [];
        for (const minecraft of minecraftVersions) {
            const directory = join(temporary, minecraft);
            await mkdir(directory);
            const latest = await getPaperJar(minecraft, join(directory, 'paper.jar'), options);
            const builds = process.env.SHARECONTROL_EVIDENCE_OUTPUT ? releaseBuilds(latest) : [latest];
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
        if (process.env.SHARECONTROL_EVIDENCE_OUTPUT) {
            await writeFile(process.env.SHARECONTROL_EVIDENCE_OUTPUT, `${JSON.stringify({
                file: basename(pluginJar),
                sha256: pluginDigest,
                version,
                testedEnvironments, servers,
                source: process.env.CANDIDATE_SOURCE ? JSON.parse(process.env.CANDIDATE_SOURCE) : undefined,
            }, null, 2)}\n`);
        }
        if (process.env.SHARECONTROL_DIGEST_OUTPUT) {
            await appendFile(process.env.SHARECONTROL_DIGEST_OUTPUT, `sha256=${pluginDigest}\n`);
        }
    } finally {
        await rm(temporary, { recursive: true, force: true });
    }
}

run().catch((error) => {
    console.error(`Paper verification failed: ${error.message}`);
    process.exitCode = 1;
});
