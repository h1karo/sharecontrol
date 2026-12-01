import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import { prepareManifest, verifiedArtifact } from './manifest.mjs';
import { readAdapters } from '../../../scripts/release/adapters.mjs';

const fixture = JSON.parse(await readFile(new URL(
    '../../../updates/src/test/resources/ru/h1karo/sharecontrol/updates/manifest-1.2.3.json', import.meta.url,
)));
const artifact = fixture.artifacts[0];
const paper = (await readAdapters()).find(adapter => adapter.id === 'paper');
const evidence = {
    version: fixture.version, file: artifact.file, sha256: artifact.sha256,
    testedEnvironments: artifact.testedEnvironments,
};
const jar = Buffer.from('sample');

test('sample bytes reproduce the production client fixture', () => {
    assert.deepEqual(JSON.parse(prepareManifest('1.2.3', [verifiedArtifact('1.2.3', paper, evidence, jar)])), fixture);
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
        { javaRuntime: 'unknown' }, { javaRuntime: '24.0.2+1' },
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
