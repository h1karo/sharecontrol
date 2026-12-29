import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { prepareDownloadedArtifacts } from './downloads.mjs';
import { findReleaseId, githubRepository, publishById, publishPreparedRelease } from './publish.mjs';
import { prepareManifest, verifiedArtifact } from './manifest.mjs';

const version = '1.2.3';
const tag = `v${version}`;
const commit = '1311f0526486fc82632385ebd8b33bbe7fec901a';
const paper = { id: 'paper', jar: 'ShareControl-Paper26.3.jar', java: 25, versions: ['26.3'] };
const fabric = { id: 'fabric', jar: 'ShareControl-Fabric26.3.jar', java: 25, versions: ['26.3'] };
const paper273 = {
    ...paper, id: 'paper-273', jar: 'ShareControl-Paper26.3-273.jar', platforms: ['paper'],
};
const paper280 = {
    ...paper, id: 'paper-280', jar: 'ShareControl-Paper26.3-280.jar', platforms: ['paper'],
};
const schemaMarker = '<!-- sharecontrol-release-schema: 1 -->\n\nConfiguration: current 1, supported 1';
const tagApi = {
    getRef: async () => ({ data: { ref: `refs/tags/${tag}`, object: { type: 'tag', sha: 'c'.repeat(40) } } }),
    getTag: async () => ({ data: {
        tag, sha: 'c'.repeat(40), object: { type: 'commit', sha: commit }, message: 'Configuration: current 1, supported 1',
    } }),
};
const evidenceName = `${paper.jar}.evidence.json`;
const validatedManifestName = `${paper.jar}.manifest.json`;

function buildFiles(adapter, text) {
    const jar = Buffer.from(text);
    const digest = createHash('sha256').update(jar).digest('hex');
    const checksum = Buffer.from(`${digest} *${adapter.jar}\n`);
    return { jar, checksum, digest };
}

const { jar, checksum, digest } = buildFiles(paper, 'sample');
const paperEnvironment = {
    minecraftVersion: '26.3', platform: { type: 'paper', version: '265' }, javaRuntime: '25.0.5.1+2-LTS',
};
const evidence = { version, file: paper.jar, sha256: digest, testedEnvironments: [paperEnvironment] };
const evidenceFile = [evidenceName, JSON.stringify(evidence)];
const manifest = await readFile(new URL('../../../updates/src/test/resources/ru/h1karo/sharecontrol/updates/manifest-1.2.3.json', import.meta.url));
const validatedManifestFile = [validatedManifestName, manifest];
const fabricFiles = buildFiles(fabric, 'verified Fabric build');
const fabricEvidence = {
    version, file: fabric.jar, sha256: fabricFiles.digest, testedEnvironments: [{
        minecraftVersion: '26.3', platform: { type: 'fabric', version: '0.17.2' }, javaRuntime: '25.0.5.1+2-LTS',
    }],
};
const fabricArtifact = {
    file: fabric.jar, sha256: fabricFiles.digest, minimumJava: fabric.java, testedEnvironments: fabricEvidence.testedEnvironments,
};
const fabricEvidenceName = `${fabric.jar}.evidence.json`;
const fabricManifestName = `${fabric.jar}.manifest.json`;
function paperFloorDownload(adapter, build, contents) {
    const files = buildFiles(adapter, contents);
    const environments = [{
        minecraftVersion: '26.3', platform: { type: 'paper', version: String(build) },
        javaRuntime: '25.0.5.1+2-LTS',
    }];
    const releaseEvidence = {
        version, file: adapter.jar, sha256: files.digest, testedEnvironments: environments,
    };
    const verified = verifiedArtifact(version, adapter, releaseEvidence, files.jar);
    return {
        artifact: verified,
        files,
        downloads: [
            [adapter.jar, files.jar],
            [`${adapter.jar}.evidence.json`, JSON.stringify(releaseEvidence)],
            [`${adapter.jar}.manifest.json`, prepareManifest(version, [verified])],
        ],
    };
}
const paper273Download = paperFloorDownload(paper273, 273, 'verified Paper build 273');
const paper280Download = paperFloorDownload(paper280, 280, 'verified Paper build 280');
const bothAdapters = [paper, fabric];
const paperDownload = [[paper.jar, jar], evidenceFile, validatedManifestFile];
const bothDownloads = [
    ...paperDownload, [fabric.jar, fabricFiles.jar], [fabricEvidenceName, JSON.stringify(fabricEvidence)],
    [fabricManifestName, prepareManifest(version, [fabricArtifact])],
];
const jarAsset = { name: paper.jar, bytes: jar, digest };
const checksumAsset = { name: `${paper.jar}.sha256`, bytes: checksum, digest: createHash('sha256').update(checksum).digest('hex') };
const manifestAsset = { name: 'sharecontrol-release.json', bytes: manifest, digest: createHash('sha256').update(manifest).digest('hex') };
const standardAssets = [jarAsset, checksumAsset, manifestAsset];
const standardUploads = standardAssets.map(({ name }) => `upload ${name}`);

function assetResponse(id, asset) {
    const digest = `sha256:${createHash('sha256').update(asset.bytes).digest('hex')}`;
    return { id, name: asset.name, state: asset.state, size: asset.bytes.length, digest };
}

function remoteInventory(assets) {
    const uploaded = new Map();
    let lastId = 0;

    function store(asset) {
        uploaded.set(++lastId, { state: 'uploaded', ...asset });
    }

    for (const asset of assets) {
        store(asset);
    }

    return { uploaded, store };
}

function fakeRepository({ draft, assets = [], body = schemaMarker, remoteCommit = commit } = {}) {
    let release = draft === undefined ? undefined : { id: 1, tag_name: tag, draft, body };
    const { uploaded, store } = remoteInventory(assets);
    const writes = [];

    const github = {
        async verifyTag(expectedTag, expectedCommit) {
            assert.equal(expectedTag, tag);
            if (expectedCommit !== remoteCommit) {
                throw new Error('Remote tag does not point to the verified commit');
            }
        },
        async findRelease(expectedTag) {
            assert.equal(expectedTag, tag);
            return release;
        },
        async releaseById(id) {
            assert.equal(id, release.id);
            return release;
        },
        async openDraft(expectedTag, expectedCommit) {
            assert.equal(expectedTag, tag);
            assert.equal(expectedCommit, commit);
            if (release) return release;
            writes.push('create draft');
            release = { id: 1, tag_name: tag, draft: true, body };
            return release;
        },
        async listAssets(releaseId) {
            assert.equal(releaseId, release.id);
            return Array.from(uploaded, ([id, asset]) => assetResponse(id, asset));
        },
        async assetInfo(id) {
            return assetResponse(id, uploaded.get(id));
        },
        async deleteAsset(id) {
            const { state, size, name } = await github.assetInfo(id);
            assert.equal(state, 'starter');
            assert.equal(size, 0);
            writes.push(`delete ${name} (${id})`);
            uploaded.delete(id);
        },
        async downloadAsset(id) {
            return uploaded.get(id).bytes;
        },
        async assetDigest(asset) {
            return asset.digest;
        },
        async uploadAsset(releaseId, asset) {
            assert.equal(releaseId, release.id);
            writes.push(`upload ${asset.name}`);
            store(asset);
        },
        async publishDraft(current) {
            assert.equal(current.id, release.id);
            assert.equal(release.draft, true);
            writes.push('publish');
            release.draft = false;
        },
    };

    return { github, store, writes };
}

async function publishRelease(github, tag, commit, assets = standardAssets) {
    const expected = assets.map(asset => ({ ...asset, size: asset.bytes.length }));
    await publishPreparedRelease(github, tag, commit, expected);
}

async function publishDownloadedRelease(github, adapters, directory, options) {
    const { assets: expected, missing } = await prepareDownloadedArtifacts(adapters, directory, version, options);
    for (const [name, bytes] of missing) {
        await writeFile(join(directory, name), bytes, { flag: 'wx' });
    }
    const assets = await Promise.all(expected.map(async asset => ({ ...asset, bytes: await readFile(join(directory, asset.name)) })));
    await publishRelease(github, tag, commit, assets);
}

test('publishes after verifying the JAR, checksum and manifest and preserves them on retry', async () => {
    const { github, writes } = fakeRepository();
    await publishRelease(github, tag, commit);
    const expected = ['create draft', ...standardUploads, 'publish'];
    assert.deepEqual(writes, expected);
    const firstAssets = await github.listAssets(1);

    await publishRelease(github, tag, commit);
    assert.deepEqual(writes, expected);
    assert.deepEqual(await github.listAssets(1), firstAssets);
});

test('uses the created draft before it appears in the list and resumes an interrupted upload', async () => {
    const { github, store, writes } = fakeRepository();
    const findRelease = github.findRelease;
    let draftListed = false;
    let lookups = 0;
    github.findRelease = async expectedTag => {
        lookups += 1;
        return draftListed ? findRelease(expectedTag) : undefined;
    };
    const uploadAsset = github.uploadAsset;
    github.uploadAsset = async (id, asset) => {
        if (asset.name === checksumAsset.name) {
            store({ ...asset, bytes: Buffer.alloc(0), state: 'starter' });
            throw new Error('HTTP 502');
        }
        await uploadAsset(id, asset);
    };
    await assert.rejects(publishRelease(github, tag, commit), /HTTP 502/);
    assert.equal(lookups, 1);
    draftListed = true;
    assert.equal((await github.findRelease(tag)).draft, true);

    github.uploadAsset = uploadAsset;
    await publishRelease(github, tag, commit);
    assert.deepEqual(writes, [
        'create draft', `upload ${jarAsset.name}`, `delete ${checksumAsset.name} (2)`, `upload ${checksumAsset.name}`, `upload ${manifestAsset.name}`, 'publish',
    ]);
    const [originalJar] = await github.listAssets(1);
    assert.equal(originalJar.id, 1);
    assert.deepEqual(await github.downloadAsset(originalJar.id), jar);
});

test('rejects an invalid release ID, a different release or a changed draft status', async () => {
    const { github, writes } = fakeRepository({ draft: true, assets: standardAssets });
    const expected = standardAssets.map(asset => ({ ...asset, size: asset.bytes.length }));
    for (const id of [undefined, NaN, 0, -1]) {
        await assert.rejects(publishById(github, id, tag, commit, expected), /release ID/);
    }
    github.releaseById = async () => ({ id: 2, tag_name: tag, draft: true });
    await assert.rejects(publishById(github, 1, tag, commit, expected), /Unexpected release/);
    github.releaseById = async () => ({ id: 1, tag_name: 'v3.1.0', draft: true });
    await assert.rejects(publishById(github, 1, tag, commit, expected), /Unexpected release/);
    let reads = 0;
    github.releaseById = async () => ({ id: 1, tag_name: tag, draft: ++reads === 1, body: schemaMarker });
    await assert.rejects(publishById(github, 1, tag, commit, expected), /draft status changed/);
    assert.deepEqual(writes, []);
});

for (const draft of [true, false]) {
    test(`checks conflicts on the ${draft ? 'draft' : 'published release'} first found by the action`, async () => {
        const wrongChecksum = { ...checksumAsset, bytes: Buffer.alloc(checksum.length) };
        const { github, writes } = fakeRepository({ draft, assets: [wrongChecksum] });
        github.findRelease = async () => undefined;
        await assert.rejects(publishRelease(github, tag, commit), /SHA-256 conflict/);
        assert.deepEqual(writes, []);
    });
}

test('preserves a published matching asset when adding its missing companion', async () => {
    const { github, writes } = fakeRepository({ draft: false, assets: [jarAsset, manifestAsset] });
    await publishRelease(github, tag, commit);
    assert.deepEqual(writes, [`upload ${checksumAsset.name}`]);
});

for (const name of ['ShareControl-Paper-dev.jar', 'obsolete.sha256', 'ShareControl-Release.json']) {
    test(`rejects unexpected ${name} before changing the draft`, async () => {
        const extra = { name, bytes: Buffer.from('old build') };
        const { github, writes } = fakeRepository({ draft: true, assets: [jarAsset, extra] });

        await assert.rejects(publishRelease(github, tag, commit), {
            message: `Unexpected draft release asset: ${name}`,
        });
        assert.deepEqual(writes, []);
        assert.equal((await github.findRelease(tag)).draft, true);
    });
}

test('allows a draft to include release notes alongside the verified assets', async () => {
    const notes = { name: 'release-notes.txt', bytes: Buffer.from('Release notes') };
    const { github, writes } = fakeRepository({ draft: true, assets: [...standardAssets, notes] });

    await publishRelease(github, tag, commit);
    assert.deepEqual(writes, ['publish']);
});

test('aborts on an existing checksum conflict before uploading the missing JAR', async () => {
    const wrongChecksum = { ...checksumAsset, bytes: Buffer.from('incorrect checksum') };
    const { github, writes } = fakeRepository({ draft: true, assets: [wrongChecksum] });
    await assert.rejects(publishRelease(github, tag, commit), /SHA-256 conflict/);
    assert.deepEqual(writes, []);
});

test('checks the checksum conflict before deleting an empty starter JAR', async () => {
    const starterJar = { ...jarAsset, bytes: Buffer.alloc(0), state: 'starter' };
    const wrongChecksum = { ...checksumAsset, bytes: Buffer.from('incorrect checksum') };
    const { github, writes } = fakeRepository({ draft: true, assets: [starterJar, wrongChecksum] });
    await assert.rejects(publishRelease(github, tag, commit), /SHA-256 conflict/);
    assert.deepEqual(writes, []);
});

test('treats nonempty starter assets and other incomplete states as conflicts', async () => {
    for (const badAsset of [
        { ...jarAsset, state: 'starter' },
        { ...jarAsset, bytes: Buffer.alloc(0), state: 'new' },
    ]) {
        const { github, writes } = fakeRepository({ draft: true, assets: [badAsset] });
        await assert.rejects(publishRelease(github, tag, commit), /SHA-256 conflict/);
        assert.deepEqual(writes, []);
    }
});

test('preserves a starter that finishes uploading during preflight', async () => {
    const starterJar = { ...jarAsset, bytes: Buffer.alloc(0), state: 'starter' };
    const { github, writes } = fakeRepository({ draft: true, assets: [starterJar] });
    github.assetInfo = async id => ({ id, name: jarAsset.name, size: jar.length, state: 'uploaded' });
    await assert.rejects(publishRelease(github, tag, commit), /changed during upload recovery/);
    assert.deepEqual(writes, []);
});

test('aborts on an existing JAR conflict in a published release', async () => {
    const wrongJar = { ...jarAsset, bytes: Buffer.from('different build') };
    const { github, writes } = fakeRepository({ draft: false, assets: [wrongJar, checksumAsset] });
    await assert.rejects(publishRelease(github, tag, commit), /SHA-256 conflict/);
    assert.deepEqual(writes, []);
});

test('withholds publication when GitHub reports a different SHA-256 for an uploaded JAR of the same size', async () => {
    const { github, writes } = fakeRepository();
    const uploadAsset = github.uploadAsset;
    github.uploadAsset = async (id, asset) => uploadAsset(id, {
        ...asset,
        bytes: asset.name === jarAsset.name ? Buffer.alloc(asset.bytes.length, 1) : asset.bytes,
    });
    await assert.rejects(publishRelease(github, tag, commit), /SHA-256 conflict/);
    assert.deepEqual(writes, ['create draft', ...standardUploads]);
    assert.equal((await github.findRelease(tag)).draft, true);
});

test('performs no release writes when the remote tag points elsewhere', async () => {
    const { github, writes } = fakeRepository({ remoteCommit: 'different commit' });
    await assert.rejects(publishRelease(github, tag, commit), /verified commit/);
    assert.deepEqual(writes, []);
});

test('resolves the exact remote tag after release lookup and propagates a missing ref', async () => {
    const repo = { owner: 'owner', repo: 'repo' };
    const api = {
        git: {
            async getRef(params) {
                assert.deepEqual(params, { ...repo, ref: `tags/${tag}` });
                throw new Error('Missing tag');
            },
        },
        repos: {
            listReleases() {},
        },
    };
    const client = { rest: api, paginate: async method => {
        assert.equal(method, api.repos.listReleases);
        return [];
    } };
    await assert.rejects(findReleaseId(githubRepository(client, { repo }), tag, commit), /Missing tag/);
});

test('withholds publication when the remote tag moves during asset upload', async () => {
    const { github, writes } = fakeRepository();
    const verifyTag = github.verifyTag;
    github.verifyTag = async (expectedTag, expectedCommit) => {
        if (writes.includes(`upload ${checksumAsset.name}`)) {
            throw new Error('Remote tag moved');
        }
        await verifyTag(expectedTag, expectedCommit);
    };
    await assert.rejects(publishRelease(github, tag, commit), /Remote tag moved/);
    assert.deepEqual(writes, ['create draft', ...standardUploads]);
    assert.equal((await github.findRelease(tag)).draft, true);
});

async function downloadDirectory(testContext, assets) {
    const directory = await mkdtemp(join(tmpdir(), 'sharecontrol-publish-'));
    testContext.after(() => rm(directory, { recursive: true, force: true }));
    for (const [name, bytes] of assets) {
        await writeFile(join(directory, name), bytes);
    }
    return directory;
}

test('publishes every downloaded adapter with its checksum and a combined manifest', async context => {
    const { github, writes } = fakeRepository();
    const directory = await downloadDirectory(context, bothDownloads);
    const combined = prepareManifest(version, [...JSON.parse(manifest).artifacts, fabricArtifact]);

    await publishDownloadedRelease(github, bothAdapters, directory, { requireManifest: true });
    const expectedAssets = [
        [paper.jar, jar], [checksumAsset.name, checksum],
        [fabric.jar, fabricFiles.jar], [`${fabric.jar}.sha256`, fabricFiles.checksum],
        [manifestAsset.name, combined],
    ];
    const expectedWrites = ['create draft', ...expectedAssets.map(([name]) => `upload ${name}`), 'publish'];
    assert.deepEqual(writes, expectedWrites);
    const actualAssets = await Promise.all((await github.listAssets(1)).map(
        async ({ id, name }) => [name, await github.downloadAsset(id)],
    ));
    assert.deepEqual(actualAssets, expectedAssets);

    await publishDownloadedRelease(github, bothAdapters, directory, { requireManifest: true });
    assert.deepEqual(writes, expectedWrites);
    assert.deepEqual(await readFile(join(directory, manifestAsset.name)), expectedAssets.at(-1)[1]);
});

test('prepares and publishes two Paper JARs with distinct build floors', async context => {
    const { github, writes } = fakeRepository();
    const downloaded = [...paper273Download.downloads, ...paper280Download.downloads];
    const directory = await downloadDirectory(context, downloaded);
    const expectedManifest = prepareManifest(version, [paper273Download.artifact, paper280Download.artifact]);

    await publishDownloadedRelease(github, [paper273, paper280], directory, { requireManifest: true });

    const releaseManifest = await readFile(join(directory, manifestAsset.name));
    assert.deepEqual(releaseManifest, expectedManifest);
    assert.deepEqual(JSON.parse(releaseManifest).artifacts.map(artifact => [
        artifact.file, artifact.sha256, artifact.testedEnvironments[0].platform.version,
    ]), [
        [paper273.jar, paper273Download.artifact.sha256, '273'],
        [paper280.jar, paper280Download.artifact.sha256, '280'],
    ]);
    assert.deepEqual(writes, [
        'create draft', `upload ${paper273.jar}`, `upload ${paper273.jar}.sha256`,
        `upload ${paper280.jar}`, `upload ${paper280.jar}.sha256`,
        `upload ${manifestAsset.name}`, 'publish',
    ]);
    const actualAssets = await Promise.all((await github.listAssets(1)).map(
        async ({ id, name }) => [name, await github.downloadAsset(id)],
    ));
    assert.deepEqual(actualAssets, [
        [paper273.jar, paper273Download.files.jar],
        [`${paper273.jar}.sha256`, paper273Download.files.checksum],
        [paper280.jar, paper280Download.files.jar],
        [`${paper280.jar}.sha256`, paper280Download.files.checksum],
        [manifestAsset.name, expectedManifest],
    ]);
});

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

test('checks later adapters for existing asset conflicts before recovering an earlier upload', async context => {
    const { github, writes } = fakeRepository({ draft: true, assets: [
        { ...jarAsset, bytes: Buffer.alloc(0), state: 'starter' },
        { name: fabric.jar, bytes: Buffer.from('conflicting Fabric JAR') },
    ] });
    const directory = await downloadDirectory(context, bothDownloads);
    await assert.rejects(publishDownloadedRelease(github, bothAdapters, directory), /SHA-256 conflict.*Fabric/);
    assert.deepEqual(writes, []);
});

test('resumes a partial upload when the existing draft is absent from the first retry lookup', async context => {
    const { github, store, writes } = fakeRepository();
    const directory = await downloadDirectory(context, bothDownloads);
    const retryDirectory = await downloadDirectory(context, bothDownloads);
    const uploadAsset = github.uploadAsset;
    const fabricChecksumName = `${fabric.jar}.sha256`;
    github.uploadAsset = async (id, asset) => {
        if (asset.name === fabricChecksumName) {
            store({ ...asset, bytes: Buffer.alloc(0), state: 'starter' });
            throw new Error('HTTP 502');
        }
        await uploadAsset(id, asset);
    };

    await assert.rejects(publishDownloadedRelease(github, bothAdapters, directory), /HTTP 502/);
    assert.equal((await github.findRelease(tag)).draft, true);
    const originalAssets = (await github.listAssets(1)).filter(asset => asset.state === 'uploaded');

    github.uploadAsset = uploadAsset;
    // The draft opener can find the existing draft when the initial release listing omits it.
    github.findRelease = async () => undefined;
    await publishDownloadedRelease(github, bothAdapters, retryDirectory);

    assert.deepEqual(writes, [
        'create draft', `upload ${paper.jar}`, `upload ${paper.jar}.sha256`, `upload ${fabric.jar}`,
        `delete ${fabricChecksumName} (4)`, `upload ${fabricChecksumName}`, `upload ${manifestAsset.name}`, 'publish',
    ]);
    assert.deepEqual((await github.listAssets(1)).slice(0, 3), originalAssets);
});

test('uses the GitHub digest or hashes the binary response for older assets', async () => {
    const downloads = [];
    const repo = { owner: 'owner', repo: 'repo' };
    const api = { getReleaseAsset: async params => {
        downloads.push(params);
        return { data: Uint8Array.from(jar).buffer };
    } };
    const github = githubRepository({ rest: { repos: api } }, { repo });
    const wrongDigest = `sha256:${'0'.repeat(64)}`;
    assert.equal(await github.assetDigest({ id: 7, digest: wrongDigest }), wrongDigest);
    assert.deepEqual(downloads, []);
    assert.equal(await github.assetDigest({ id: 7, digest: null }), `sha256:${digest}`);
    assert.deepEqual(downloads, [{ ...repo, asset_id: 7, headers: { accept: 'application/octet-stream' } }]);
});

test('uploads the checked bytes to the inspected release ID and preserves its notes', async context => {
    const directory = await downloadDirectory(context, [[paper.jar, jar]]);
    const repo = { owner: 'owner', repo: 'repo' };
    const calls = [];
    const api = {
        uploadReleaseAsset: async params => calls.push(params),
        updateRelease: async params => {
            calls.push(params);
            return { data: { draft: false } };
        },
    };
    const github = githubRepository({ rest: { repos: api } }, { repo }, directory);
    await github.uploadAsset(417, jarAsset);
    assert.deepEqual(calls[0], { ...repo, release_id: 417, name: paper.jar, data: jar,
        headers: { 'content-type': 'application/octet-stream', 'content-length': jar.length } });
    await github.publishDraft({ id: 417, body: 'Existing notes' });
    assert.deepEqual(calls[1], { ...repo, release_id: 417, draft: false });
});

test('withholds publication when a successful upload still leaves the checksum missing', async () => {
    const { github, writes } = fakeRepository({ draft: true, assets: [jarAsset, manifestAsset] });
    github.uploadAsset = async () => {};
    await assert.rejects(publishRelease(github, tag, commit), /Some assets are missing/);
    assert.deepEqual(writes, []);
});

test('withholds publication while the manifest is missing and completes the draft on retry', async () => {
    const { github, writes } = fakeRepository({ draft: true, assets: [jarAsset, checksumAsset] });
    const uploadAsset = github.uploadAsset;
    github.uploadAsset = async () => {};
    await assert.rejects(publishRelease(github, tag, commit), /Some assets are missing/);
    assert.equal((await github.findRelease(tag)).draft, true);
    assert.deepEqual(writes, []);

    github.uploadAsset = uploadAsset;
    await publishRelease(github, tag, commit);
    assert.deepEqual(writes, [`upload ${manifestAsset.name}`, 'publish']);
});

for (const body of [null, '<!-- sharecontrol-release-schema: 2 -->', `${schemaMarker}\n<!-- sharecontrol-release-schema: 2 -->`]) {
    test(`rejects a producer marker conflict across retries (${body})`, async () => {
        const { github, writes } = fakeRepository({ draft: true, assets: standardAssets, body });
        await assert.rejects(publishRelease(github, tag, commit), /Producer marker.*conflict/);
        assert.deepEqual(writes, []);
    });
}

test('rechecks the producer marker before publishing a completed draft', async () => {
    const { github, writes } = fakeRepository({ draft: true, assets: standardAssets });
    const releaseById = github.releaseById;
    let reads = 0;
    github.releaseById = async id => ({
        ...await releaseById(id),
        body: ++reads === 1 ? schemaMarker : '<!-- sharecontrol-release-schema: 2 -->',
    });
    await assert.rejects(publishRelease(github, tag, commit), /Producer marker.*conflict/);
    assert.deepEqual(writes, []);
});

for (const [field, replacement] of [
    ['digest', manifest.toString().replace(digest, '0'.repeat(64))],
    ['Java runtime', manifest.toString().replace('25.0.5.1+2-LTS', '25.0.5.1+3-LTS')],
    ['whitespace', manifest.toString() + '\n'],
]) {
    test(`stops before asset recovery when the existing manifest differs in ${field}`, async () => {
        const { github, writes } = fakeRepository({ draft: true, assets: [
            { ...jarAsset, bytes: Buffer.alloc(0), state: 'starter' },
            { ...manifestAsset, bytes: Buffer.from(replacement) },
        ] });
        await assert.rejects(publishRelease(github, tag, commit), /SHA-256 conflict.*sharecontrol-release.json/);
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

test('creates a marked draft with generated notes and uses the returned ID', async () => {
    const repo = { owner: 'owner', repo: 'repo' };
    const calls = [];
    const api = {
        createRelease: async params => {
            calls.push(['draft', params]);
            return { data: { id: 417 } };
        },
    };
    const client = {
        rest: { repos: api, git: { ...tagApi, getRef: async params => {
            calls.push(['tag', params]);
            return tagApi.getRef();
        } } },
        graphql: async (_, parameters) => {
            assert.deepEqual(parameters, { ...repo, cursor: null });
            return { repository: { releases: { nodes: [], pageInfo: { hasNextPage: false } } } };
        },
    };
    const github = githubRepository(client, { repo, serverUrl: 'https://github.com', runId: 456 });
    assert.deepEqual(await github.openDraft(tag, commit), { id: 417 });
    assert.deepEqual(calls, [
        ['tag', { ...repo, ref: `tags/${tag}` }],
        ['draft', { ...repo, tag_name: tag, target_commitish: commit, name: tag, draft: true,
            body: `${schemaMarker}\n\n[Server checks and JAR checksums](https://github.com/owner/repo/actions/runs/456)`,
            generate_release_notes: true }],
    ]);
});

test('uses the ID of an existing draft omitted from the REST list without replacing its body', async () => {
    const repo = { owner: 'owner', repo: 'repo' };
    const client = {
        rest: { repos: {} },
        graphql: async () => ({ repository: { releases: {
            nodes: [{ databaseId: 417, tagName: tag }],
            pageInfo: { hasNextPage: false },
        } } }),
    };
    const github = githubRepository(client, { repo });
    assert.deepEqual(await github.openDraft(tag, commit), { id: 417 });
});

test('recovers the release ID when creation reports an existing tag release', async () => {
    const repo = { owner: 'owner', repo: 'repo' };
    const existing = { id: 417, tag_name: tag, draft: true, body: schemaMarker };
    const api = {
        createRelease: async () => {
            throw Object.assign(new Error('Release already exists'), {
                status: 422, response: { data: { errors: [{ code: 'already_exists' }] } },
            });
        },
        listReleases() {},
    };
    const client = {
        rest: { repos: api, git: tagApi },
        graphql: async () => ({ repository: { releases: { nodes: [], pageInfo: { hasNextPage: false } } } }),
        paginate: async method => {
            assert.equal(method, api.listReleases);
            return [existing];
        },
    };
    const github = githubRepository(client, { repo });
    assert.deepEqual(await github.openDraft(tag, commit), existing);
});
