import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import { findReleaseId, githubRepository, publishById } from './publish.mjs';
import { prepareManifest } from './manifest.mjs';
import {
    version, tag, commit, paper, fabric, paper273, paper280, schemaMarker, tagApi, manifest, fabricFiles,
    fabricArtifact, paper273Download, paper280Download, bothAdapters, bothDownloads, jarAsset,
    checksumAsset, manifestAsset, standardAssets, standardUploads, fakeRepository, publishRelease,
    publishDownloadedRelease, downloadDirectory, jar, digest, checksum,
} from './fixtures/publication.mjs';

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
