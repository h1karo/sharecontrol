import { releaseBuilds } from '../../../scripts/release/paper-server.mjs';
import { createHash } from 'node:crypto';
import { readFile, writeFile } from 'node:fs/promises';
import { basename } from 'node:path';
import { jarNamePattern, readAdapters, validateAdapters } from '../../../scripts/release/adapters.mjs';
import { platformPriorityKey } from '../../../scripts/release/platform-compatibility.mjs';
import { javaRuntimeFeature } from '../../../scripts/release/java-runtime-version.mjs';

function environmentKey({ minecraftVersion, platform }) {
    return JSON.stringify([minecraftVersion, platform.type, platform.version]);
}

export function verifiedArtifact(version, adapter, evidence, jarBytes) {
    const digest = createHash('sha256').update(jarBytes).digest('hex');
    if (evidence?.file !== adapter.jar || !jarNamePattern.test(evidence.file)) {
        throw new Error(`Invalid evidence filename for ${adapter.id}`);
    }
    if (!jarBytes.length || digest !== evidence.sha256) {
        throw new Error(`Verified SHA-256 differs from the release artifact ${adapter.jar}`);
    }
    if (!/^(?:0|[1-9]\d*)(?:\.(?:0|[1-9]\d*)){2}$/u.test(version) || version !== evidence.version) {
        throw new Error('Verified plugin version differs from the release version');
    }
    if (!Array.isArray(evidence.testedEnvironments) || evidence.testedEnvironments.length === 0) {
        throw new Error(`Missing tested environments for ${adapter.jar}`);
    }
    const platforms = adapter.platforms ?? [adapter.id];
    const minimumJava = adapter.minimumJava ?? adapter.java;
    const minimumJavaCoverage = new Map();
    const testedEnvironments = evidence.testedEnvironments.map(environment => {
        const { tested, javaFeature } = verifyEnvironment(adapter, platforms, minimumJava, environment);
        const key = environmentKey(tested);
        minimumJavaCoverage.set(key, javaFeature === minimumJava || minimumJavaCoverage.get(key) === true);
        return tested;
    });
    if (evidence.source || evidence.servers) verifyServers(adapter, evidence.servers, testedEnvironments);
    verifyCoverage(adapter, testedEnvironments, minimumJava, minimumJavaCoverage);
    return { file: evidence.file, sha256: digest, minimumJava, testedEnvironments };
}

function verifyEnvironment(adapter, platforms, minimumJava, environment) {
    const { minecraftVersion, platform, javaRuntime } = environment ?? {};
    const javaFeature = javaRuntimeFeature(javaRuntime);
    if (!adapter.versions.includes(minecraftVersion) || !platforms.includes(platform?.type) ||
        platformPriorityKey(platform?.type, platform?.version) === undefined ||
        !Number.isInteger(javaFeature) || javaFeature < minimumJava) {
        throw new Error(`Invalid verified environment for ${adapter.jar}`);
    }
    const tested = { minecraftVersion, platform: { type: platform.type, version: platform.version }, javaRuntime };
    return { tested, javaFeature };
}

function verifyCoverage(adapter, testedEnvironments, minimumJava, minimumJavaCoverage) {
    const testedVersions = new Set(testedEnvironments.map(({ minecraftVersion }) => minecraftVersion));
    if (testedVersions.size !== adapter.versions.length) {
        throw new Error(`Incomplete server verification for ${adapter.jar}`);
    }
    for (const [key, testedOnMinimum] of minimumJavaCoverage) {
        if (!testedOnMinimum) {
            throw new Error(`${adapter.jar} requires a verification on Java ${minimumJava} for ${key}`);
        }
    }
}

function verifyServers(adapter, servers, environments) {
    if (!Array.isArray(servers) || servers.length !== environments.length) throw new Error('Missing server pins');
    for (const minecraft of adapter.versions) {
        const latest = servers.filter(pin => pin.minecraft === minecraft && pin.latest === true);
        if (latest.length !== 1) throw new Error('Expected one latest stable Paper build');
        const expected = releaseBuilds(latest[0]);
        const pins = servers.filter(pin => pin.minecraft === minecraft);
        if (pins.length !== expected.length || pins.some((pin, index) =>
            pin.id !== expected[index].id || pin.sha256 !== expected[index].sha256 ||
            !/^[a-f0-9]{64}$/u.test(pin.sha256) || !Number.isSafeInteger(pin.id) ||
            pin.latest !== (index === pins.length - 1)) || new Set(pins.map(pin => pin.sha256)).size !== pins.length) {
            throw new Error('Unexpected Paper build coverage');
        }
    }
    if (servers.some(({ minecraft, id }, i) => environments[i].minecraftVersion !== minecraft ||
        environments[i].platform.type !== 'paper' || environments[i].platform.version !== String(id) ||
        environments[i].javaRuntime !== environments[0].javaRuntime)) {
        throw new Error('Server pins differ from tested environments');
    }
}

export function prepareManifest(version, artifacts) {
    const filesByEnvironment = new Map();
    for (const { file, testedEnvironments } of artifacts) {
        for (const environment of testedEnvironments) {
            const { minecraftVersion, platform } = environment;
            const priority = platformPriorityKey(platform.type, platform.version);
            if (priority === undefined) {
                throw new Error(`Invalid ${platform.type} platform version ${platform.version}`);
            }
            const key = JSON.stringify([minecraftVersion, platform.type, priority]);
            const existing = filesByEnvironment.get(key);
            if (existing !== undefined && existing !== file) {
                throw new Error(
                    `Both ${existing} and ${file} have the same selection priority for ${environmentKey(environment)}`,
                );
            }
            filesByEnvironment.set(key, file);
        }
    }
    const manifest = {
        schemaVersion: 1, version, channel: 'stable', artifacts,
    };
    return Buffer.from(JSON.stringify(manifest, null, 2) + '\n');
}

if (import.meta.main) {
    const [version, evidencePath, jarPath, outputPath, catalogOption, catalogPath, ...extraArguments] =
        process.argv.slice(2);
    if ((catalogOption !== undefined && catalogOption !== '--catalog') || extraArguments.length > 0) {
        throw new Error('Usage: manifest.mjs <version> <evidence> <jar> <output> [--catalog <file>]');
    }
    if (catalogOption === '--catalog' && !catalogPath) {
        throw new Error('Missing adapter catalog path');
    }
    const evidence = JSON.parse(await readFile(evidencePath, 'utf8'));
    const adapters = catalogPath === undefined
        ? await readAdapters()
        : validateAdapters(JSON.parse(await readFile(catalogPath, 'utf8')));
    const adapter = adapters.find(({ jar }) => jar === basename(jarPath));
    if (!adapter) throw new Error('Expected a JAR in the adapter catalog');
    const artifact = verifiedArtifact(version, adapter, evidence, await readFile(jarPath));
    await writeFile(outputPath, prepareManifest(version, [artifact]));
}
