import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import test from 'node:test';
import { prepareManifest, verifiedArtifact } from './manifest.mjs';

const fixture = JSON.parse(await readFile(new URL(
    '../../../updates/src/test/resources/ru/h1karo/sharecontrol/updates/manifest-1.2.3.json', import.meta.url,
)));
const artifact = fixture.artifacts[0];
const paper = {
    id: 'paper',
    jar: 'ShareControl-Paper26.3.jar',
    java: 25,
    minimumJava: 25,
    versions: ['26.3'],
};
const evidence = {
    version: fixture.version, file: artifact.file, sha256: artifact.sha256,
    testedEnvironments: artifact.testedEnvironments,
};
const jar = Buffer.from('sample');
const verifiedPaper = verifiedArtifact('1.2.3', paper, evidence, jar);

test('sample bytes reproduce the production client fixture', () => {
    assert.deepEqual(JSON.parse(prepareManifest('1.2.3', [verifiedArtifact('1.2.3', paper, evidence, jar)])), fixture);
});

test('preserves Java runtime versions with optional information and no build number', () => {
    for (const javaRuntime of ['25+-LTS', '25-ea-LTS']) {
        const testedEnvironments = [{ ...evidence.testedEnvironments[0], javaRuntime }];
        const verified = verifiedArtifact('1.2.3', paper, { ...evidence, testedEnvironments }, jar);
        assert.deepEqual(verified.testedEnvironments, testedEnvironments);
    }
});

test('synthetic manifest rehearsal uses its fixed adapter catalog when live coverage expands', async t => {
    const directory = await mkdtemp(join(tmpdir(), 'sharecontrol-manifest-'));
    t.after(() => rm(directory, { recursive: true, force: true }));

    const jarPath = join(directory, paper.jar);
    const evidencePath = join(directory, 'evidence.json');
    const outputPath = join(directory, 'manifest.json');
    const futureCatalogPath = join(directory, 'future-adapters.json');
    const rehearsalCatalogPath = join(directory, 'rehearsal-adapters.json');
    const manifestScript = fileURLToPath(new URL('./manifest.mjs', import.meta.url));

    await writeFile(jarPath, jar);
    await writeFile(evidencePath, JSON.stringify(evidence));
    await writeFile(futureCatalogPath, JSON.stringify([{ ...paper, versions: ['26.3', '26.4'] }]));
    await writeFile(rehearsalCatalogPath, JSON.stringify([paper]));

    assert.throws(() => execFileSync(process.execPath, [
        manifestScript, '1.2.3', evidencePath, jarPath, outputPath, '--catalog', futureCatalogPath,
    ], { stdio: 'ignore' }));
    execFileSync(process.execPath, [
        manifestScript, '1.2.3', evidencePath, jarPath, outputPath, '--catalog', rehearsalCatalogPath,
    ]);

    assert.deepEqual(JSON.parse(await readFile(outputPath, 'utf8')), fixture);
});

test('rejects a different descriptor version, filename, digest or unsupported environment', () => {
    for (const change of [
        { version: '1.2.4' }, { file: 'ShareControl-Paper.jar' }, { sha256: '0'.repeat(64) },
    ]) {
        assert.throws(() => verifiedArtifact('1.2.3', paper, { ...evidence, ...change }, jar));
    }
    for (const change of [
        { minecraftVersion: '26.4' }, { platform: { type: 'paper', version: 265 } },
        { platform: { type: 'papre', version: '265' } },
        { javaRuntime: 'unknown' }, { javaRuntime: '24.0.2+1' }, { javaRuntime: '25.0' },
    ]) {
        const testedEnvironments = [{ ...evidence.testedEnvironments[0], ...change }];
        assert.throws(() => verifiedArtifact('1.2.3', paper, { ...evidence, testedEnvironments }, jar));
    }
    assert.throws(() => verifiedArtifact('1.2.3', paper, evidence, Buffer.from('other')));
});

test('requires a tested environment for each Minecraft version in the adapter catalog', () => {
    const adapter = { ...paper, versions: ['26.3', '26.4'] };
    assert.throws(() => verifiedArtifact('1.2.3', adapter, evidence, jar), /Incomplete server verification/);
    const testedEnvironments = [evidence.testedEnvironments[0], {
        minecraftVersion: '26.4', platform: { type: 'paper', version: '273' }, javaRuntime: '25.0.5.1+2-LTS',
    }];
    const artifact = verifiedArtifact('1.2.3', adapter, { ...evidence, testedEnvironments }, jar);
    assert.deepEqual(artifact.testedEnvironments, testedEnvironments);
    assert.equal(artifact.minimumJava, 25);
});

test('preserves both the minimum Java and a newer verified runtime for the same environment', () => {
    const adapter = { ...paper, java: 25, minimumJava: 21 };
    const testedEnvironments = [
        { ...evidence.testedEnvironments[0], javaRuntime: '21.0.9+10-LTS' },
        evidence.testedEnvironments[0],
    ];
    const artifact = verifiedArtifact('1.2.3', adapter, { ...evidence, testedEnvironments }, jar);
    assert.equal(artifact.minimumJava, 21);
    assert.deepEqual(artifact.testedEnvironments, testedEnvironments);
});

test('requires a run at minimum Java for each advertised platform version', () => {
    const adapter = { ...paper, java: 25, minimumJava: 21 };
    const tested = evidence.testedEnvironments[0];
    const testedEnvironments = [
        { ...tested, javaRuntime: '21.0.9+10-LTS' },
        { ...tested, platform: { type: 'paper', version: '273' } },
    ];
    assert.throws(
        () => verifiedArtifact('1.2.3', adapter, { ...evidence, testedEnvironments }, jar),
        /requires a verification on Java 21.*"273"/,
    );
});

test('allows different JARs to cover distinct Paper build floors', () => {
    const laterBuild = {
        ...verifiedPaper,
        file: 'ShareControl-Paper26.3-274.jar',
        sha256: 'c'.repeat(64),
        testedEnvironments: [{
            ...verifiedPaper.testedEnvironments[0],
            platform: { type: 'paper', version: '274' },
        }],
    };

    assert.doesNotThrow(() => prepareManifest('1.2.3', [verifiedPaper, laterBuild]));
});

test('rejects different JARs with the same Paper build priority', () => {
    const sameBuild = {
        ...verifiedPaper,
        file: 'ShareControl-Paper26.3-copy.jar',
        sha256: 'c'.repeat(64),
    };

    assert.throws(() => prepareManifest('1.2.3', [verifiedPaper, sameBuild]), /same selection priority/);
});

test('allows Paper build floors for different Minecraft versions', () => {
    const nextMinecraft = {
        ...verifiedPaper,
        file: 'ShareControl-Paper26.4.jar',
        sha256: 'c'.repeat(64),
        testedEnvironments: [{
            ...verifiedPaper.testedEnvironments[0],
            minecraftVersion: '26.4',
            platform: { type: 'paper', version: '274' },
        }],
    };

    assert.doesNotThrow(() => prepareManifest('1.2.3', [verifiedPaper, nextMinecraft]));
});

test('allows one JAR to record multiple Paper build floors', () => {
    const artifactWithFloors = {
        ...verifiedPaper,
        testedEnvironments: [
            ...verifiedPaper.testedEnvironments,
            {
                ...verifiedPaper.testedEnvironments[0],
                platform: { type: 'paper', version: '274' },
            },
        ],
    };

    assert.doesNotThrow(() => prepareManifest('1.2.3', [artifactWithFloors]));
});

test('keeps other platform versions exact and rejects duplicate selection priorities', () => {
    const fabricAt0172 = {
        ...verifiedPaper,
        file: 'ShareControl-Fabric26.3.jar',
        testedEnvironments: [{
            ...verifiedPaper.testedEnvironments[0],
            platform: { type: 'fabric', version: '0.17.2' },
        }],
    };
    const fabricAt0173 = {
        ...fabricAt0172,
        file: 'ShareControl-Fabric26.3-next.jar',
        sha256: 'e'.repeat(64),
        testedEnvironments: [{
            ...fabricAt0172.testedEnvironments[0],
            platform: { type: 'fabric', version: '0.17.3' },
        }],
    };

    assert.doesNotThrow(() => prepareManifest('1.2.3', [fabricAt0172, fabricAt0173]));
    const duplicateVersion = { ...fabricAt0173, testedEnvironments: fabricAt0172.testedEnvironments };

    assert.throws(() => prepareManifest('1.2.3', [fabricAt0172, duplicateVersion]), /same selection priority/);
});

test('rejects malformed or out-of-range Paper build floors', () => {
    for (const version of ['0', '0273', '+273', '2147483648']) {
        const testedEnvironments = [{
            ...evidence.testedEnvironments[0],
            platform: { type: 'paper', version },
        }];
        assert.throws(
            () => verifiedArtifact('1.2.3', paper, { ...evidence, testedEnvironments }, jar),
            /Invalid verified environment/,
        );
    }
});
