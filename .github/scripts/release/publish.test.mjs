import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { findReleaseId, githubRepository, prepareDownloadedArtifacts, publishById } from './publish.mjs';

const tag = 'v3.0.0';
const commit = '1311f0526486fc82632385ebd8b33bbe7fec901a';
const paper = { id: 'paper', jar: 'ShareControl-Paper26.3.jar' };
const legacy = { id: 'paper-legacy', jar: 'ShareControl-Paper-Legacy.jar' };

function buildFiles(adapter, text) {
    const jar = Buffer.from(text);
    const digest = createHash('sha256').update(jar).digest('hex');
    const checksum = Buffer.from(`${digest} *${adapter.jar}\n`);
    return { jar, checksum, digest };
}

const { jar, checksum, digest } = buildFiles(paper, 'verified build');
const jarAsset = { name: paper.jar, bytes: jar, digest };
const checksumAsset = { name: `${paper.jar}.sha256`, bytes: checksum, digest: createHash('sha256').update(checksum).digest('hex') };

function fakeRepository({ draft, assets = [], remoteCommit = commit } = {}) {
    let release = draft === undefined ? undefined : { id: 1, tag_name: tag, draft };
    const uploaded = new Map();
    const writes = [];
    let lastId = 0;

    function store(asset) {
        uploaded.set(++lastId, { state: 'uploaded', ...asset });
    }

    function assetInfo(id, asset) {
        const digest = `sha256:${createHash('sha256').update(asset.bytes).digest('hex')}`;
        return { id, name: asset.name, state: asset.state, size: asset.bytes.length, digest };
    }

    for (const asset of assets) {
        store(asset);
    }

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
            release = { id: 1, tag_name: tag, draft: true };
            return release;
        },
        async listAssets(releaseId) {
            assert.equal(releaseId, release.id);
            return Array.from(uploaded, ([id, asset]) => assetInfo(id, asset));
        },
        async assetInfo(id) {
            return assetInfo(id, uploaded.get(id));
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

async function publishRelease(github, tag, commit, assets) {
    const existingId = await findReleaseId(github, tag, commit);
    const id = existingId ?? (await github.openDraft(tag, commit)).id;
    const expected = assets.map(asset => ({ ...asset, size: asset.bytes.length }));
    await publishById(github, id, tag, commit, expected);
}

async function publishDownloadedRelease(github, adapters, directory) {
    const expected = await prepareDownloadedArtifacts(adapters, directory);
    const assets = await Promise.all(expected.map(async asset => ({ ...asset, bytes: await readFile(join(directory, asset.name)) })));
    await publishRelease(github, tag, commit, assets);
}

test('publishes after verifying both uploaded assets and preserves them on retry', async () => {
    const { github, writes } = fakeRepository();
    await publishRelease(github, tag, commit, [jarAsset, checksumAsset]);
    const expected = ['create draft', `upload ${jarAsset.name}`, `upload ${checksumAsset.name}`, 'publish'];
    assert.deepEqual(writes, expected);

    await publishRelease(github, tag, commit, [jarAsset, checksumAsset]);
    assert.deepEqual(writes, expected);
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
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /HTTP 502/);
    assert.equal(lookups, 1);
    draftListed = true;
    assert.equal((await github.findRelease(tag)).draft, true);

    github.uploadAsset = uploadAsset;
    await publishRelease(github, tag, commit, [jarAsset, checksumAsset]);
    assert.deepEqual(writes, [
        'create draft', `upload ${jarAsset.name}`, `delete ${checksumAsset.name} (2)`, `upload ${checksumAsset.name}`, 'publish',
    ]);
    const [originalJar] = await github.listAssets(1);
    assert.equal(originalJar.id, 1);
    assert.deepEqual(await github.downloadAsset(originalJar.id), jar);
});

test('rejects an invalid release ID, a different release or a changed draft status', async () => {
    const { github, writes } = fakeRepository({ draft: true, assets: [jarAsset, checksumAsset] });
    const expected = [jarAsset, checksumAsset].map(asset => ({ ...asset, size: asset.bytes.length }));
    for (const id of [undefined, NaN, 0, -1]) {
        await assert.rejects(publishById(github, id, tag, commit, expected), /release ID/);
    }
    github.releaseById = async () => ({ id: 2, tag_name: tag, draft: true });
    await assert.rejects(publishById(github, 1, tag, commit, expected), /Unexpected release/);
    github.releaseById = async () => ({ id: 1, tag_name: 'v3.1.0', draft: true });
    await assert.rejects(publishById(github, 1, tag, commit, expected), /Unexpected release/);
    let reads = 0;
    github.releaseById = async () => ({ id: 1, tag_name: tag, draft: ++reads === 1 });
    await assert.rejects(publishById(github, 1, tag, commit, expected), /draft status changed/);
    assert.deepEqual(writes, []);
});

for (const draft of [true, false]) {
    test(`checks conflicts on the ${draft ? 'draft' : 'published release'} first found by the action`, async () => {
        const wrongChecksum = { ...checksumAsset, bytes: Buffer.alloc(checksum.length) };
        const { github, writes } = fakeRepository({ draft, assets: [wrongChecksum] });
        github.findRelease = async () => undefined;
        await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /SHA-256 conflict/);
        assert.deepEqual(writes, []);
    });
}

test('preserves a published matching asset when adding its missing companion', async () => {
    const { github, writes } = fakeRepository({ draft: false, assets: [jarAsset] });
    await publishRelease(github, tag, commit, [jarAsset, checksumAsset]);
    assert.deepEqual(writes, [`upload ${checksumAsset.name}`]);
});

for (const name of ['ShareControl-Paper-dev.jar', 'obsolete.sha256']) {
    test(`rejects unexpected ${name} before changing the draft`, async () => {
        const extra = { name, bytes: Buffer.from('old build') };
        const { github, writes } = fakeRepository({ draft: true, assets: [jarAsset, extra] });

        await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), {
            message: `Unexpected draft release asset: ${name}`,
        });
        assert.deepEqual(writes, []);
        assert.equal((await github.findRelease(tag)).draft, true);
    });
}

test('allows a draft to include release notes alongside the verified assets', async () => {
    const notes = { name: 'release-notes.txt', bytes: Buffer.from('Release notes') };
    const { github, writes } = fakeRepository({ draft: true, assets: [jarAsset, checksumAsset, notes] });

    await publishRelease(github, tag, commit, [jarAsset, checksumAsset]);
    assert.deepEqual(writes, ['publish']);
});

test('aborts on an existing checksum conflict before uploading the missing JAR', async () => {
    const wrongChecksum = { ...checksumAsset, bytes: Buffer.from('incorrect checksum') };
    const { github, writes } = fakeRepository({ draft: true, assets: [wrongChecksum] });
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /SHA-256 conflict/);
    assert.deepEqual(writes, []);
});

test('checks the checksum conflict before deleting an empty starter JAR', async () => {
    const starterJar = { ...jarAsset, bytes: Buffer.alloc(0), state: 'starter' };
    const wrongChecksum = { ...checksumAsset, bytes: Buffer.from('incorrect checksum') };
    const { github, writes } = fakeRepository({ draft: true, assets: [starterJar, wrongChecksum] });
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /SHA-256 conflict/);
    assert.deepEqual(writes, []);
});

test('treats nonempty starter assets and other incomplete states as conflicts', async () => {
    for (const badAsset of [
        { ...jarAsset, state: 'starter' },
        { ...jarAsset, bytes: Buffer.alloc(0), state: 'new' },
    ]) {
        const { github, writes } = fakeRepository({ draft: true, assets: [badAsset] });
        await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /SHA-256 conflict/);
        assert.deepEqual(writes, []);
    }
});

test('preserves a starter that finishes uploading during preflight', async () => {
    const starterJar = { ...jarAsset, bytes: Buffer.alloc(0), state: 'starter' };
    const { github, writes } = fakeRepository({ draft: true, assets: [starterJar] });
    github.assetInfo = async id => ({ id, name: jarAsset.name, size: jar.length, state: 'uploaded' });
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /changed during upload recovery/);
    assert.deepEqual(writes, []);
});

test('aborts on an existing JAR conflict in a published release', async () => {
    const wrongJar = { ...jarAsset, bytes: Buffer.from('different build') };
    const { github, writes } = fakeRepository({ draft: false, assets: [wrongJar, checksumAsset] });
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /SHA-256 conflict/);
    assert.deepEqual(writes, []);
});

test('withholds publication when GitHub reports a different SHA-256 for an uploaded JAR of the same size', async () => {
    const { github, writes } = fakeRepository();
    const uploadAsset = github.uploadAsset;
    github.uploadAsset = async (id, asset) => uploadAsset(id, {
        ...asset,
        bytes: asset.name === jarAsset.name ? Buffer.alloc(asset.bytes.length, 1) : asset.bytes,
    });
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /SHA-256 conflict/);
    assert.deepEqual(writes, ['create draft', `upload ${jarAsset.name}`, `upload ${checksumAsset.name}`]);
    assert.equal((await github.findRelease(tag)).draft, true);
});

test('performs no release writes when the remote tag points elsewhere', async () => {
    const { github, writes } = fakeRepository({ remoteCommit: 'different commit' });
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /verified commit/);
    assert.deepEqual(writes, []);
});

test('resolves the exact remote tag after release lookup and propagates a missing ref', async () => {
    const repo = { owner: 'owner', repo: 'repo' };
    const api = {
        repos: {
            async getCommit(params) {
                assert.deepEqual(params, { ...repo, ref: 'refs/tags/v3.0.0' });
                throw new Error('Missing tag');
            },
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
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /Remote tag moved/);
    assert.deepEqual(writes, ['create draft', `upload ${jarAsset.name}`, `upload ${checksumAsset.name}`]);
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

test('publishes every downloaded adapter with its generated checksum', async context => {
    const { github, writes } = fakeRepository();
    const legacyFiles = buildFiles(legacy, 'verified legacy build');
    const directory = await downloadDirectory(context, [[paper.jar, jar], [legacy.jar, legacyFiles.jar]]);

    await publishDownloadedRelease(github, [paper, legacy], directory);
    const expectedAssets = [
        [paper.jar, jar], [checksumAsset.name, checksum],
        [legacy.jar, legacyFiles.jar], [`${legacy.jar}.sha256`, legacyFiles.checksum],
    ];
    const expectedWrites = ['create draft', ...expectedAssets.map(([name]) => `upload ${name}`), 'publish'];
    assert.deepEqual(writes, expectedWrites);
    const actualAssets = await Promise.all((await github.listAssets(1)).map(
        async ({ id, name }) => [name, await github.downloadAsset(id)],
    ));
    assert.deepEqual(actualAssets, expectedAssets);
});

test('rejects a missing downloaded adapter before staging checksums or recovering a draft', async context => {
    const { github, writes } = fakeRepository({
        draft: true,
        assets: [jarAsset, { ...checksumAsset, bytes: Buffer.alloc(0), state: 'starter' }],
    });
    const directory = await downloadDirectory(context, [[paper.jar, jar]]);

    await assert.rejects(publishDownloadedRelease(github, [paper, legacy], directory), /Missing verified JAR: ShareControl-Paper-Legacy.jar/);
    assert.deepEqual(await readdir(directory), [paper.jar]);
    assert.deepEqual(writes, []);
});

test('rejects additional downloaded files before writing a checksum', async context => {
    const directory = await downloadDirectory(context, [[paper.jar, jar], [legacy.jar, jar]]);
    await assert.rejects(prepareDownloadedArtifacts([paper], directory), /Expected exactly the selected adapter JARs/);
    assert.deepEqual((await readdir(directory)).sort(), [paper.jar, legacy.jar].sort());
});

test('checks later adapters for existing asset conflicts before recovering an earlier upload', async context => {
    const { github, writes } = fakeRepository({ draft: true, assets: [
        { ...jarAsset, bytes: Buffer.alloc(0), state: 'starter' },
        { name: legacy.jar, bytes: Buffer.from('conflicting legacy JAR') },
    ] });
    const directory = await downloadDirectory(context, [[paper.jar, jar], [legacy.jar, buildFiles(legacy, 'verified legacy build').jar]]);
    await assert.rejects(publishDownloadedRelease(github, [paper, legacy], directory), /SHA-256 conflict.*Paper-Legacy/);
    assert.deepEqual(writes, []);
});

test('resumes a partial upload when the existing draft is absent from the first retry lookup', async context => {
    const { github, store, writes } = fakeRepository();
    const downloaded = [[paper.jar, jar], [legacy.jar, buildFiles(legacy, 'verified legacy build').jar]];
    const directory = await downloadDirectory(context, downloaded);
    const retryDirectory = await downloadDirectory(context, downloaded);
    const uploadAsset = github.uploadAsset;
    const legacyChecksumName = `${legacy.jar}.sha256`;
    github.uploadAsset = async (id, asset) => {
        if (asset.name === legacyChecksumName) {
            store({ ...asset, bytes: Buffer.alloc(0), state: 'starter' });
            throw new Error('HTTP 502');
        }
        await uploadAsset(id, asset);
    };

    await assert.rejects(publishDownloadedRelease(github, [paper, legacy], directory), /HTTP 502/);
    assert.equal((await github.findRelease(tag)).draft, true);
    const originalAssets = (await github.listAssets(1)).filter(asset => asset.state === 'uploaded');

    github.uploadAsset = uploadAsset;
    // The action finds the existing draft when the initial release listing still omits it.
    github.findRelease = async () => undefined;
    await publishDownloadedRelease(github, [paper, legacy], retryDirectory);

    assert.deepEqual(writes, [
        'create draft', `upload ${paper.jar}`, `upload ${paper.jar}.sha256`, `upload ${legacy.jar}`,
        `delete ${legacyChecksumName} (4)`, `upload ${legacyChecksumName}`, 'publish',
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
    const { github, writes } = fakeRepository({ draft: true, assets: [jarAsset] });
    github.uploadAsset = async () => {};
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /Some assets are missing/);
    assert.deepEqual(writes, []);
});
