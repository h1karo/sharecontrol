import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { prepareDownloadedArtifacts } from '../downloads.mjs';
import { publishPreparedRelease } from '../publish.mjs';

export const version = '1.2.3';
export const tag = `v${version}`;
export const commit = '1311f0526486fc82632385ebd8b33bbe7fec901a';
export const paper = { id: 'paper', jar: 'ShareControl-Paper26.3.jar', java: 25, versions: ['26.3'] };
export const fabric = { id: 'fabric', jar: 'ShareControl-Fabric26.3.jar', java: 25, versions: ['26.3'] };
export const paper273 = {
    ...paper, id: 'paper-273', jar: 'ShareControl-Paper26.3-273.jar', platforms: ['paper'],
};
export const paper280 = {
    ...paper, id: 'paper-280', jar: 'ShareControl-Paper26.3-280.jar', platforms: ['paper'],
};
export const schemaMarker = '<!-- sharecontrol-release-schema: 1 -->\n\nConfiguration: current 1, supported 1';
export const tagApi = {
    getRef: async () => ({ data: { ref: `refs/tags/${tag}`, object: { type: 'tag', sha: 'c'.repeat(40) } } }),
    getTag: async () => ({ data: {
        tag, sha: 'c'.repeat(40), object: { type: 'commit', sha: commit }, message: 'Configuration: current 1, supported 1',
    } }),
};
export const evidenceName = `${paper.jar}.evidence.json`;
export const validatedManifestName = `${paper.jar}.manifest.json`;

function buildFiles(adapter, text) {
    const jar = Buffer.from(text);
    const digest = createHash('sha256').update(jar).digest('hex');
    const checksum = Buffer.from(`${digest} *${adapter.jar}\n`);
    return { jar, checksum, digest };
}

export const { jar, checksum, digest } = buildFiles(paper, 'sample');
export const paperEnvironment = {
    minecraftVersion: '26.3', platform: { type: 'paper', version: '265' }, javaRuntime: '25.0.5.1+2-LTS',
};
export const evidence = { version, file: paper.jar, sha256: digest, testedEnvironments: [paperEnvironment] };
export const evidenceFile = [evidenceName, JSON.stringify(evidence)];
export const manifest = await readFile(new URL('../../../../updates/src/test/resources/ru/h1karo/sharecontrol/updates/manifest-1.2.3.json', import.meta.url));
const validatedManifestFile = [validatedManifestName, manifest];
export const fabricFiles = buildFiles(fabric, 'verified Fabric build');
export const fabricEvidence = {
    version, file: fabric.jar, sha256: fabricFiles.digest, testedEnvironments: [{
        minecraftVersion: '26.3', platform: { type: 'fabric', version: '0.17.2' }, javaRuntime: '25.0.5.1+2-LTS',
    }],
};
export const fabricArtifact = {
    file: fabric.jar, sha256: fabricFiles.digest, minimumJava: fabric.java, testedEnvironments: fabricEvidence.testedEnvironments,
};
export const fabricEvidenceName = `${fabric.jar}.evidence.json`;
export const fabricManifestName = `${fabric.jar}.manifest.json`;

function manifestBytes(artifacts) {
    return Buffer.from(JSON.stringify({
        schemaVersion: 1, version, channel: 'stable', artifacts,
    }, null, 2) + '\n');
}

function paperFloorDownload(adapter, build, javaRuntime, contents) {
    const files = buildFiles(adapter, contents);
    const environments = [{
        minecraftVersion: '26.3', platform: { type: 'paper', version: build }, javaRuntime,
    }];
    const releaseEvidence = {
        version, file: adapter.jar, sha256: files.digest, testedEnvironments: environments,
    };
    const artifact = { file: adapter.jar, sha256: files.digest, minimumJava: 25, testedEnvironments: environments };
    return {
        artifact,
        files,
        downloads: [
            [adapter.jar, files.jar],
            [`${adapter.jar}.evidence.json`, JSON.stringify(releaseEvidence)],
            [`${adapter.jar}.manifest.json`, manifestBytes([artifact])],
        ],
    };
}
export const paper273Download = paperFloorDownload(paper273, '273', '25.0.5.1+2-LTS', 'verified Paper build 273');
export const paper280Download = paperFloorDownload(paper280, '280', '25.0.6+7-LTS', 'verified Paper build 280');
export const paperFloorsManifest = manifestBytes([paper273Download.artifact, paper280Download.artifact]);
export const combinedManifest = manifestBytes([...JSON.parse(manifest).artifacts, fabricArtifact]);
export const bothAdapters = [paper, fabric];
export const paperDownload = [[paper.jar, jar], evidenceFile, validatedManifestFile];
export const bothDownloads = [
    ...paperDownload, [fabric.jar, fabricFiles.jar], [fabricEvidenceName, JSON.stringify(fabricEvidence)],
    [fabricManifestName, manifestBytes([fabricArtifact])],
];
export const jarAsset = { name: paper.jar, bytes: jar, digest };
export const checksumAsset = { name: `${paper.jar}.sha256`, bytes: checksum, digest: createHash('sha256').update(checksum).digest('hex') };
export const manifestAsset = { name: 'sharecontrol-release.json', bytes: manifest, digest: createHash('sha256').update(manifest).digest('hex') };
export const standardAssets = [jarAsset, checksumAsset, manifestAsset];
export const standardUploads = standardAssets.map(({ name }) => `upload ${name}`);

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

export function fakeRepository({ draft, assets = [], body = schemaMarker, remoteCommit = commit } = {}) {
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

export async function publishRelease(github, tag, commit, assets = standardAssets) {
    const expected = assets.map(asset => ({ ...asset, size: asset.bytes.length }));
    await publishPreparedRelease(github, tag, commit, expected);
}

export async function publishDownloadedRelease(github, adapters, directory, options) {
    const { assets: expected, writeMissingCompanions } = await prepareDownloadedArtifacts(adapters, directory, version, options);
    await writeMissingCompanions();
    const assets = await Promise.all(expected.map(async asset => ({ ...asset, bytes: await readFile(join(directory, asset.name)) })));
    await publishRelease(github, tag, commit, assets);
}

export async function downloadDirectory(testContext, assets) {
    const directory = await mkdtemp(join(tmpdir(), 'sharecontrol-publish-'));
    testContext.after(() => rm(directory, { recursive: true, force: true }));
    for (const [name, bytes] of assets) {
        await writeFile(join(directory, name), bytes);
    }
    return directory;
}
