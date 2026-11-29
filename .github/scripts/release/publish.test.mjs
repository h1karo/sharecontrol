import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { githubRepository, prepareDownloadedArtifacts, publishRelease, publishVerifiedRelease } from './publish.mjs';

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

const { jar, checksum } = buildFiles(paper, 'verified build');
const jarAsset = { name: paper.jar, bytes: jar, contentType: 'application/java-archive' };
const checksumAsset = { name: `${paper.jar}.sha256`, bytes: checksum, contentType: 'text/plain' };

function fakeRepository({ draft, assets = [], remoteCommit = commit } = {}) {
    let release = draft === undefined ? undefined : { id: 1, draft };
    const uploaded = new Map();
    const writes = [];
    let lastId = 0;

    function store(asset) {
        uploaded.set(++lastId, { state: 'uploaded', ...asset });
    }

    function assetInfo(id, asset) {
        return { id, name: asset.name, state: asset.state, size: asset.bytes.length };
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
        async createDraft(expectedTag, expectedCommit) {
            assert.equal(expectedTag, tag);
            assert.equal(expectedCommit, commit);
            assert.equal(release, undefined);
            writes.push('create draft');
            release = { id: 1, draft: true };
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
        async uploadAsset(releaseId, asset) {
            assert.equal(releaseId, release.id);
            writes.push(`upload ${asset.name}`);
            store(asset);
        },
        async publishDraft(releaseId) {
            assert.equal(releaseId, release.id);
            assert.equal(release.draft, true);
            writes.push('publish');
            release.draft = false;
        },
    };

    return { github, store, writes };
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

test('retries a draft after an interrupted upload and keeps the matching JAR', async () => {
    const { github, store, writes } = fakeRepository();
    const uploadAsset = github.uploadAsset;
    github.uploadAsset = async (id, asset) => {
        if (asset === checksumAsset) {
            store({ ...asset, bytes: Buffer.alloc(0), state: 'starter' });
            throw new Error('HTTP 502');
        }
        await uploadAsset(id, asset);
    };
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /HTTP 502/);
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

test('withholds publication when downloaded JAR bytes differ after upload', async () => {
    const { github, writes } = fakeRepository();
    github.downloadAsset = async () => Buffer.from('corrupted upload');
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /SHA-256 conflict/);
    assert.deepEqual(writes, ['create draft', `upload ${jarAsset.name}`, `upload ${checksumAsset.name}`]);
    assert.equal((await github.findRelease(tag)).draft, true);
});

test('performs no release writes when the remote tag points elsewhere', async () => {
    const { github, writes } = fakeRepository({ remoteCommit: 'different commit' });
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /verified commit/);
    assert.deepEqual(writes, []);
});

test('withholds publication when the remote tag moves during asset upload', async () => {
    const { github, writes } = fakeRepository();
    const verifyTag = github.verifyTag;
    github.verifyTag = async (expectedTag, expectedCommit) => {
        if (writes.length > 0) {
            throw new Error('Remote tag moved');
        }
        await verifyTag(expectedTag, expectedCommit);
    };
    await assert.rejects(publishRelease(github, tag, commit, [jarAsset, checksumAsset]), /Remote tag moved/);
    assert.deepEqual(writes, ['create draft', `upload ${jarAsset.name}`, `upload ${checksumAsset.name}`]);
    assert.equal((await github.findRelease(tag)).draft, true);
});

function candidate(id, adapter, attempt, text, expired = false) {
    const files = buildFiles(adapter, text);
    return { metadata: { id, name: `verified-${adapter.id}-${attempt}-${files.digest}`, expired }, files };
}

function withVerification(repository, candidates) {
    const downloads = [];
    const { github } = repository;
    github.listRunArtifacts = async () => candidates.map(candidate => candidate.metadata);
    github.downloadVerifiedArtifact = async (id, name) => {
        downloads.push([id, name]);
        return candidates.find(candidate => candidate.metadata.id === id).files;
    };
    return downloads;
}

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

test('publishes every adapter from its newest available attempt and retries without release writes', async () => {
    const repository = fakeRepository();
    const latestPaper = candidate(3, paper, 3, 'new Paper verification');
    const priorLegacy = candidate(2, legacy, 2, 'successful legacy verification');
    const downloads = withVerification(repository, [
        candidate(1, paper, 1, 'superseded Paper verification'),
        candidate(7, paper, 4, 'future attempt'),
        latestPaper,
        candidate(4, legacy, 3, 'expired verification', true),
        priorLegacy,
        candidate(5, { id: 'unconfigured', jar: 'ShareControl-Other.jar' }, 3, 'not part of release'),
    ]);
    const { github, writes } = repository;
    const adapters = [paper, legacy];

    await publishVerifiedRelease(github, tag, commit, adapters, 3);
    const expectedDownloads = [[3, paper.jar], [2, legacy.jar]];
    const expectedAssets = [
        [paper.jar, latestPaper.files.jar], [`${paper.jar}.sha256`, latestPaper.files.checksum],
        [legacy.jar, priorLegacy.files.jar], [`${legacy.jar}.sha256`, priorLegacy.files.checksum],
    ];
    const expectedWrites = ['create draft', ...expectedAssets.map(([name]) => `upload ${name}`), 'publish'];
    assert.deepEqual(downloads, expectedDownloads);
    assert.deepEqual(writes, expectedWrites);
    const actualAssets = await Promise.all((await github.listAssets(1)).map(
        async ({ id, name }) => [name, await github.downloadAsset(id)],
    ));
    assert.deepEqual(actualAssets, expectedAssets);

    await publishVerifiedRelease(github, tag, commit, adapters, 3);
    assert.deepEqual(downloads, [...expectedDownloads, ...expectedDownloads]);
    assert.deepEqual(writes, expectedWrites);
});

test('rejects missing or ambiguous verification before downloading or mutating a release', async () => {
    for (const [candidates, error] of [
        [
            [candidate(2, legacy, 3, 'future attempt'), candidate(3, legacy, 2, 'expired verification', true)],
            /No verified artifact for adapter paper-legacy/,
        ],
        [
            [candidate(2, legacy, 2, 'legacy verification'), candidate(3, legacy, 2, 'conflicting legacy verification')],
            /Multiple verified artifacts for adapter paper-legacy in attempt 2/,
        ],
    ]) {
        const repository = fakeRepository();
        const downloads = withVerification(repository, [candidate(1, paper, 2, 'Paper verification'), ...candidates]);
        const { github, writes } = repository;

        await assert.rejects(publishVerifiedRelease(github, tag, commit, [paper, legacy], 2), error);
        assert.deepEqual(downloads, []);
        assert.deepEqual(writes, []);
    }
});

test('rejects invalid bytes or a mismatched sidecar for a later adapter before any release writes', async () => {
    for (const [unverified, error] of [
        [buildFiles(legacy, 'different but internally consistent bytes'), /does not match the server-tested SHA-256/],
        [{ checksum: Buffer.from('incorrect checksum') }, /\.sha256 does not match the verified JAR/],
    ]) {
        const repository = fakeRepository();
        const legacyCandidate = candidate(2, legacy, 2, 'verified legacy bytes');
        legacyCandidate.files = { ...legacyCandidate.files, ...unverified };
        const downloads = withVerification(repository, [
            candidate(1, paper, 2, 'Paper verification'),
            legacyCandidate,
            candidate(3, legacy, 1, 'older but intact legacy verification'),
        ]);
        const { github, writes } = repository;

        await assert.rejects(publishVerifiedRelease(github, tag, commit, [paper, legacy], 2), error);
        assert.deepEqual(downloads, [[1, paper.jar], [2, legacy.jar]]);
        assert.deepEqual(writes, []);
    }
});

test('checks later adapters for existing asset conflicts before recovering an earlier upload', async () => {
    const repository = fakeRepository({ draft: true, assets: [
        { ...jarAsset, bytes: Buffer.alloc(0), state: 'starter' },
        { name: legacy.jar, bytes: Buffer.from('conflicting legacy JAR') },
    ] });
    withVerification(repository, [candidate(1, paper, 2, 'Paper verification'), candidate(2, legacy, 1, 'legacy verification')]);
    const { github, writes } = repository;

    await assert.rejects(publishVerifiedRelease(github, tag, commit, [paper, legacy], 2), /SHA-256 conflict.*Paper-Legacy/);
    assert.deepEqual(writes, []);
});

test('resumes a partial upload of the second adapter without replacing verified assets', async () => {
    const repository = fakeRepository();
    const paperCandidate = candidate(1, paper, 1, 'Paper verification');
    const legacyCandidate = candidate(2, legacy, 1, 'legacy verification');
    withVerification(repository, [paperCandidate, legacyCandidate]);
    const { github, store, writes } = repository;
    const uploadAsset = github.uploadAsset;
    const legacyChecksumName = `${legacy.jar}.sha256`;
    github.uploadAsset = async (id, asset) => {
        if (asset.name === legacyChecksumName) {
            store({ ...asset, bytes: Buffer.alloc(0), state: 'starter' });
            throw new Error('HTTP 502');
        }
        await uploadAsset(id, asset);
    };

    await assert.rejects(publishVerifiedRelease(github, tag, commit, [paper, legacy], 1), /HTTP 502/);
    assert.equal((await github.findRelease(tag)).draft, true);
    const originalAssets = (await github.listAssets(1)).filter(asset => asset.state === 'uploaded');

    github.uploadAsset = uploadAsset;
    await publishVerifiedRelease(github, tag, commit, [paper, legacy], 2);
    assert.deepEqual(writes, [
        'create draft', `upload ${paper.jar}`, `upload ${paper.jar}.sha256`, `upload ${legacy.jar}`,
        `delete ${legacyChecksumName} (4)`, `upload ${legacyChecksumName}`, 'publish',
    ]);
    assert.deepEqual((await github.listAssets(1)).slice(0, 3), originalAssets);
});

test('lists all artifact pages scoped to the workflow run', async ({ mock }) => {
    const calls = [];
    const first = Array.from({ length: 100 }, (_, index) => ({ id: index + 1 }));
    const second = [{ id: 101 }];
    mock.method(globalThis, 'fetch', async url => {
        calls.push(url);
        const artifacts = calls.length === 1 ? first : second;
        return Response.json({ total_count: 101, artifacts });
    });
    const github = githubRepository('owner/repo', 'unused-token', '42');

    assert.deepEqual(await github.listRunArtifacts(), [...first, ...second]);
    assert.deepEqual(calls, [
        'https://api.github.com/repos/owner/repo/actions/runs/42/artifacts?per_page=100&page=1',
        'https://api.github.com/repos/owner/repo/actions/runs/42/artifacts?per_page=100&page=2',
    ]);
});
