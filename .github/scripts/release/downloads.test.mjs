import assert from 'node:assert/strict';
import { readFile, readdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import { prepareDownloadedArtifacts } from './downloads.mjs';
import { prepareManifest } from './manifest.mjs';
import {
    version, paper, fabric, evidenceName, validatedManifestName, paperEnvironment, evidence,
    evidenceFile, manifest, fabricFiles, fabricEvidence, fabricArtifact, fabricEvidenceName,
    fabricManifestName, bothAdapters, paperDownload, bothDownloads, jarAsset, checksumAsset,
    manifestAsset, fakeRepository, publishDownloadedRelease, downloadDirectory, jar, digest, checksum,
} from './fixtures/publication.mjs';

test('rejects a missing downloaded adapter before staging checksums or recovering a draft', async context => {
    const { github, writes } = fakeRepository({
        draft: true,
        assets: [jarAsset, { ...checksumAsset, bytes: Buffer.alloc(0), state: 'starter' }],
    });
    const directory = await downloadDirectory(context, paperDownload);

    await assert.rejects(publishDownloadedRelease(github, bothAdapters, directory), /Missing verified JAR: ShareControl-Fabric26.3.jar/);
    assert.deepEqual((await readdir(directory)).sort(), paperDownload.map(([name]) => name).sort());
    assert.deepEqual(writes, []);
});

for (const missing of [fabricEvidenceName, fabricManifestName]) {
    test(`rejects missing ${missing} before preparing any release assets`, async context => {
        const { github, writes } = fakeRepository();
        const downloaded = bothDownloads.filter(([name]) => name !== missing);
        const directory = await downloadDirectory(context, downloaded);

        await assert.rejects(publishDownloadedRelease(github, bothAdapters, directory, { requireManifest: true }), /Missing /);
        assert.deepEqual((await readdir(directory)).sort(), downloaded.map(([name]) => name).sort());
        assert.deepEqual(writes, []);
    });
}

test('rejects two verified JARs with the same Paper build priority', async context => {
    const { github, writes } = fakeRepository();
    const otherAdapter = { ...fabric, platforms: ['paper'] };
    const testedEnvironments = [paperEnvironment];
    const downloaded = [
        ...paperDownload,
        [otherAdapter.jar, fabricFiles.jar],
        [fabricEvidenceName, JSON.stringify({ ...fabricEvidence, testedEnvironments })],
        [fabricManifestName, prepareManifest(version, [{ ...fabricArtifact, testedEnvironments }])],
    ];
    const directory = await downloadDirectory(context, downloaded);

    await assert.rejects(
        publishDownloadedRelease(github, [paper, otherAdapter], directory, { requireManifest: true }),
        /same selection priority/,
    );
    assert.deepEqual((await readdir(directory)).sort(), downloaded.map(([name]) => name).sort());
    assert.deepEqual(writes, []);
});

test('preserves a conflicting previously prepared aggregate manifest before writing checksums', async context => {
    const { github, writes } = fakeRepository();
    const downloaded = [...bothDownloads, [manifestAsset.name, manifest]];
    const directory = await downloadDirectory(context, downloaded);

    await assert.rejects(
        publishDownloadedRelease(github, bothAdapters, directory, { requireManifest: true }),
        /Conflicting prepared release asset.*sharecontrol-release\.json/,
    );
    assert.deepEqual((await readdir(directory)).sort(), downloaded.map(([name]) => name).sort());
    assert.deepEqual(await readFile(join(directory, manifestAsset.name)), manifest);
    assert.deepEqual(writes, []);
});

test('rejects additional downloaded files before writing a checksum', async context => {
    const directory = await downloadDirectory(context, [evidenceFile, [paper.jar, jar], [fabric.jar, jar]]);
    await assert.rejects(prepareDownloadedArtifacts([paper], directory, version), /Unexpected file in the verified download directory/);
    assert.deepEqual((await readdir(directory)).sort(), [paper.jar, fabric.jar, evidenceName].sort());
});

test('requires a prevalidated manifest for publication', async context => {
    const directory = await downloadDirectory(context, [evidenceFile, [paper.jar, jar]]);
    await assert.rejects(prepareDownloadedArtifacts([paper], directory, version, { requireManifest: true }), /Missing validated adapter release manifest/);
    assert.deepEqual((await readdir(directory)).sort(), [paper.jar, evidenceName].sort());
});

for (const [field, original, changed] of [
    ['schema version', '"schemaVersion": 1', '"schemaVersion": 2'],
    ['version', '"version": "1.2.3"', '"version": "1.2.4"'],
    ['filename', paper.jar, 'ShareControl-Paper.jar'],
    ['Minecraft version', '"minecraftVersion": "26.3"', '"minecraftVersion": "26.4"'],
    ['Paper build', '"version": "265"', '"version": "266"'],
    ['Java runtime', paperEnvironment.javaRuntime, '25.0.5.1+3-LTS'],
    ['minimum Java', '"minimumJava": 25', '"minimumJava": 26'],
    ['platform', '"type": "paper"', '"type": "spigot"'],
    ['digest', digest, '0'.repeat(64)],
]) {
    test(`rejects a prepared manifest with a different ${field} before staging assets or creating a draft`, async context => {
        const { github, writes } = fakeRepository();
        const conflictingManifest = Buffer.from(manifest.toString().replace(original, changed));
        const directory = await downloadDirectory(context, [evidenceFile, [paper.jar, jar], [validatedManifestName, conflictingManifest]]);
        await assert.rejects(publishDownloadedRelease(github, [paper], directory, { requireManifest: true }), /Conflicting prepared release asset.*\.jar\.manifest\.json/);
        assert.deepEqual(await readFile(join(directory, validatedManifestName)), conflictingManifest);
        assert.deepEqual((await readdir(directory)).sort(), [paper.jar, evidenceName, validatedManifestName].sort());
        assert.deepEqual(writes, []);
    });
}

for (const [field, value, message] of [
    ['file', fabric.jar, /evidence filename/],
    ['sha256', '0'.repeat(64), /SHA-256/],
]) {
    test(`rejects an evidence ${field} mismatch before staging assets or creating a draft`, async context => {
        const { github, writes } = fakeRepository();
        const changedEvidence = JSON.stringify({ ...evidence, [field]: value });
        const directory = await downloadDirectory(context, [[paper.jar, jar], [evidenceName, changedEvidence]]);
        await assert.rejects(publishDownloadedRelease(github, [paper], directory), message);
        assert.deepEqual((await readdir(directory)).sort(), [paper.jar, evidenceName].sort());
        assert.deepEqual(writes, []);
    });
}

test('exclusive writes stop at a competing checksum and reconcile a partial download on retry', async t => {
    const directory = await downloadDirectory(t, paperDownload);
    const prepare = () => prepareDownloadedArtifacts([paper], directory, version, { requireManifest: true });
    const prepared = await prepare();
    const path = join(directory, checksumAsset.name);
    await writeFile(path, 'competing bytes');
    await assert.rejects(prepared.writeMissingCompanions(), { code: 'EEXIST' });
    assert.equal(await readFile(path, 'utf8'), 'competing bytes');
    await assert.rejects(readFile(join(directory, manifestAsset.name)), { code: 'ENOENT' });
    await assert.rejects(prepare(), /Conflicting prepared release asset/);

    await writeFile(path, checksum);
    const retry = await prepare();
    await retry.writeMissingCompanions();
    assert.deepEqual(await readFile(path), checksum);
    assert.deepEqual(await readFile(join(directory, manifestAsset.name)), manifest);
    const complete = await prepare();
    await complete.writeMissingCompanions();
});
