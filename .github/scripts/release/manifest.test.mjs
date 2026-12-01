import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import { prepareManifest } from './manifest.mjs';

const fixture = JSON.parse(await readFile(new URL(
    '../../../updates/src/test/resources/ru/h1karo/sharecontrol/updates/manifest-1.2.3.json', import.meta.url,
)));
const artifact = fixture.artifacts[0];
const evidence = {
    version: fixture.version, file: artifact.file, sha256: artifact.sha256, ...artifact.testedEnvironments[0],
};
const jar = Buffer.from('sample');

test('sample bytes reproduce the production client fixture', () => {
    assert.deepEqual(JSON.parse(prepareManifest('1.2.3', evidence, jar)), fixture);
});

test('rejects a different descriptor version, filename, digest or unsupported environment', () => {
    for (const change of [
        { version: '1.2.4' }, { file: 'ShareControl-Paper.jar' }, { sha256: '0'.repeat(64) },
        { minecraftVersion: '26.4' }, { paperBuild: 0 }, { javaRuntime: 'unknown' },
    ]) {
        assert.throws(() => prepareManifest('1.2.3', { ...evidence, ...change }, jar));
    }
    assert.throws(() => prepareManifest('1.2.3', evidence, Buffer.from('other')));
});
