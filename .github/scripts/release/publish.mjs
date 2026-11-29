import { createHash } from 'node:crypto';
import { readdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { readAdapters } from '../../../scripts/release/adapters.mjs';

function sha256(bytes) {
    return createHash('sha256').update(bytes).digest('hex');
}

export async function prepareDownloadedArtifacts(adapters, directory) {
    const files = await readdir(directory, { withFileTypes: true });
    const jarNames = adapters.map(({ jar }) => jar);
    for (const name of jarNames) {
        if (!files.some(file => file.isFile() && file.name === name)) {
            throw new Error(`Missing verified JAR: ${name}`);
        }
    }
    if (files.length !== jarNames.length) {
        throw new Error('Expected exactly the selected adapter JARs in the download directory');
    }

    const expected = [];
    for (const name of jarNames) {
        const jar = await readFile(join(directory, name));
        const digest = sha256(jar);
        const checksumName = `${name}.sha256`;
        const checksum = Buffer.from(`${digest} *${name}\n`);
        await writeFile(join(directory, checksumName), checksum, { flag: 'wx' });
        expected.push(
            { name, size: jar.length, digest },
            { name: checksumName, size: checksum.length, digest: sha256(checksum) },
        );
        console.log(`Downloaded ${name} with SHA-256 ${digest}`);
    }
    return expected;
}

function isEmptyStarter(asset) {
    return asset.state === 'starter' && asset.size === 0;
}

async function assetsToUpload(github, release, expectedAssets) {
    const remoteAssets = await github.listAssets(release.id);
    if (release.draft) {
        const expectedNames = new Set(expectedAssets.map(asset => asset.name));
        for (const { name } of remoteAssets) {
            if (/\.(?:jar|sha256)$/iu.test(name) && !expectedNames.has(name)) {
                throw new Error(`Unexpected draft release asset: ${name}`);
            }
        }
    }

    const pending = [];
    for (const asset of expectedAssets) {
        const matches = remoteAssets.filter(existing => existing.name === asset.name);
        if (matches.length === 0) {
            pending.push({ asset });
            continue;
        }

        const [existing] = matches;
        // GitHub can leave an empty starter asset when an upload returns HTTP 502.
        if (matches.length === 1 && isEmptyStarter(existing)) {
            pending.push({ asset, starterId: existing.id });
            continue;
        }
        if (matches.length !== 1 || existing.state !== 'uploaded' || existing.size !== asset.size ||
            await github.assetDigest(existing) !== `sha256:${asset.digest}`) {
            throw new Error(`SHA-256 conflict for existing release asset ${asset.name}`);
        }
    }
    return pending;
}

export async function findReleaseId(github, tag, commit) {
    const release = await github.findRelease(tag);
    await github.verifyTag(tag, commit);
    return release?.id;
}

export async function publishById(github, id, tag, commit, expected) {
    if (!Number.isSafeInteger(id) || id < 1) throw new Error('Expected a release ID');
    const release = await github.releaseById(id);
    if (release.id !== id || release.tag_name !== tag) throw new Error(`Unexpected release for ${tag}`);

    // Inspect the entire target before recovering or uploading any asset.
    const pending = await assetsToUpload(github, release, expected);
    await github.verifyTag(tag, commit);
    for (const { asset, starterId } of pending) {
        if (starterId !== undefined) {
            const current = await github.assetInfo(starterId);
            if (current.name !== asset.name || !isEmptyStarter(current)) {
                throw new Error(`Release asset ${asset.name} changed during upload recovery`);
            }
            await github.deleteAsset(starterId);
        }
        await github.uploadAsset(id, asset);
    }

    const current = await github.releaseById(id);
    if (current.id !== id || current.tag_name !== tag || current.draft !== release.draft) {
        throw new Error(`Release tag or draft status changed for ${tag}`);
    }
    if ((await assetsToUpload(github, current, expected)).length > 0) {
        throw new Error(`Some assets are missing from the release for ${tag}`);
    }
    await github.verifyTag(tag, commit);
    if (current.draft) await github.publishDraft(current);
}

export function githubRepository(client, context, directory) {
    const repo = context.repo;
    const api = client.rest.repos;
    return {
        async verifyTag(tag, commit) {
            const { data } = await api.getCommit({ ...repo, ref: `refs/tags/${tag}` });
            if (data.sha !== commit) throw new Error(`Remote tag ${tag} does not point to the verified commit ${commit}`);
        },
        async findRelease(tag) {
            const releases = await client.paginate(api.listReleases, { ...repo, per_page: 100 });
            const matches = releases.filter(release => release.tag_name === tag);
            if (matches.length > 1) throw new Error(`Multiple releases use ${tag}`);
            return matches[0];
        },
        releaseById: async id => (await api.getRelease({ ...repo, release_id: id })).data,
        listAssets: id => client.paginate(api.listReleaseAssets, { ...repo, release_id: id, per_page: 100 }),
        assetInfo: async id => (await api.getReleaseAsset({ ...repo, asset_id: id })).data,
        deleteAsset: id => api.deleteReleaseAsset({ ...repo, asset_id: id }),
        async assetDigest({ id, digest }) {
            if (digest) return digest;
            const { data } = await api.getReleaseAsset({ ...repo, asset_id: id, headers: { accept: 'application/octet-stream' } });
            return `sha256:${sha256(Buffer.from(data))}`;
        },
        async uploadAsset(id, asset) {
            const data = await readFile(join(directory, asset.name));
            if (sha256(data) !== asset.digest) throw new Error(`Local SHA-256 changed for ${asset.name}`);
            await api.uploadReleaseAsset({
                ...repo, release_id: id, name: asset.name, data,
                headers: { 'content-type': 'application/octet-stream', 'content-length': data.length },
            });
        },
        async publishDraft(release) {
            const runUrl = `${context.serverUrl}/${repo.owner}/${repo.repo}/actions/runs/${context.runId}`;
            const params = { ...repo, release_id: release.id, draft: false };
            if (!release.body) params.body = `See the [verification run](${runUrl}) for server startup checks and JAR SHA-256 digests.`;
            const { data } = await api.updateRelease(params);
            if (data.draft !== false) throw new Error(`GitHub did not publish release ${release.id}`);
        },
    };
}

export async function prepare({ github, context, core }) {
    const directory = 'verified';
    const assets = await prepareDownloadedArtifacts(await readAdapters(), directory);
    const id = await findReleaseId(githubRepository(github, context, directory), process.env.TAG, process.env.TESTED_COMMIT);
    core.setOutput('assets', assets);
    if (id !== undefined) core.setOutput('release-id', id);
}

export async function publish({ github, context }) {
    await publishById(githubRepository(github, context, 'verified'), Number(process.env.RELEASE_ID),
        process.env.TAG, process.env.TESTED_COMMIT, JSON.parse(process.env.EXPECTED_ASSETS));
}
