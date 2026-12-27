import { verifyDownloads, verifyPromotion } from './candidate.mjs';
import { createHash } from 'node:crypto';
import { readdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { readAdapters } from '../../../scripts/release/adapters.mjs';
import { prepareManifest, verifiedArtifact } from './manifest.mjs';
import { configuration, verifyAnnotation, verifyConfiguration, verifyQualification } from './qualification.mjs';

const manifestName = 'sharecontrol-release.json';
const schemaMarker = '<!-- sharecontrol-release-schema: 1 -->';

function sha256(bytes) {
    return createHash('sha256').update(bytes).digest('hex');
}

export async function prepareDownloadedArtifacts(adapters, directory, version, { requireManifest = false } = {}) {
    const files = await readdir(directory, { withFileTypes: true });
    const allowedNames = new Set([manifestName, ...adapters.flatMap(({ jar }) => [
        jar, `${jar}.evidence.json`, `${jar}.manifest.json`, `${jar}.sha256`,
    ])]);
    if (files.some(file => !file.isFile() || !allowedNames.has(file.name))) {
        throw new Error('Unexpected file in the verified download directory');
    }

    const existing = new Set(files.map(file => file.name));
    const expected = [];
    const companions = [];
    const artifacts = [];
    for (const adapter of adapters) {
        const name = adapter.jar;
        const evidenceName = `${name}.evidence.json`;
        const validatedManifestName = `${name}.manifest.json`;
        if (!existing.has(name)) throw new Error(`Missing verified JAR: ${name}`);
        if (!existing.has(evidenceName)) throw new Error(`Missing server verification evidence: ${evidenceName}`);
        if (requireManifest && !existing.has(validatedManifestName)) {
            throw new Error(`Missing validated adapter release manifest: ${validatedManifestName}`);
        }

        const jar = await readFile(join(directory, name));
        const evidence = JSON.parse(await readFile(join(directory, evidenceName), 'utf8'));
        const artifact = verifiedArtifact(version, adapter, evidence, jar);
        if (existing.has(validatedManifestName)) {
            const validated = await readFile(join(directory, validatedManifestName));
            if (!validated.equals(prepareManifest(version, [artifact]))) {
                throw new Error(`Conflicting prepared release asset: ${validatedManifestName}`);
            }
        }
        artifacts.push(artifact);

        const digest = artifact.sha256;
        const checksumName = `${name}.sha256`;
        const checksum = Buffer.from(`${digest} *${name}\n`);
        companions.push([checksumName, checksum]);
        expected.push(
            { name, size: jar.length, digest },
            { name: checksumName, size: checksum.length, digest: sha256(checksum) },
        );
        console.error(`Downloaded ${name} with SHA-256 ${digest}`);
    }
    // Keep the manifest last so an interrupted upload leaves its draft visibly incomplete.
    const manifest = prepareManifest(version, artifacts);
    companions.push([manifestName, manifest]);
    expected.push({ name: manifestName, size: manifest.length, digest: sha256(manifest) });
    for (const [name, bytes] of companions) {
        if (existing.has(name) && !(await readFile(join(directory, name))).equals(bytes)) {
            throw new Error(`Conflicting prepared release asset: ${name}`);
        }
    }
    for (const [name, bytes] of companions) {
        if (!existing.has(name)) await writeFile(join(directory, name), bytes, { flag: 'wx' });
    }
    return expected;
}

function verifyReleaseMarker(release, runUrl) {
    if (runUrl && !release.body?.includes(`[Server checks and JAR checksums](${runUrl})`)) {
        throw new Error('Missing candidate verification link');
    }
    const markers = release.body?.match(/<!--\s*sharecontrol-release-schema:[\s\S]*?(?:-->|$)/gu);
    if (markers?.length !== 1 || markers[0] !== schemaMarker || release.prerelease) {
        throw new Error(`Producer marker or release channel conflict for ${release.tag_name}`);
    }
    verifyConfiguration(release.body);
}

function isEmptyStarter(asset) {
    return asset.state === 'starter' && asset.size === 0;
}

async function assetsToUpload(github, release, expectedAssets) {
    const remoteAssets = await github.listAssets(release.id);
    if (release.draft) {
        const expectedNames = new Set(expectedAssets.map(asset => asset.name));
        for (const { name } of remoteAssets) {
            if ((/\.(?:jar|sha256)$/iu.test(name) || name.toLowerCase() === manifestName) && !expectedNames.has(name)) {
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

export async function publishPreparedRelease(github, tag, commit, expected) {
    const existingId = await findReleaseId(github, tag, commit);
    const id = existingId ?? (await github.openDraft(tag, commit)).id;
    await publishById(github, id, tag, commit, expected);
}

export async function publishById(github, id, tag, commit, expected) {
    if (!Number.isSafeInteger(id) || id < 1) throw new Error('Expected a release ID');
    const release = await github.releaseById(id);
    if (release.id !== id || release.tag_name !== tag) throw new Error(`Unexpected release for ${tag}`);
    verifyReleaseMarker(release, github.runUrl);

    // Inspect the entire target before recovering or uploading any asset.
    const pending = await assetsToUpload(github, release, expected);
    await github.verifyTag(tag, commit);
    for (const { asset, starterId } of pending) {
        if (starterId !== undefined) {
            const current = await github.assetInfo(starterId);
            if (current.name !== asset.name || !isEmptyStarter(current)) {
                throw new Error(`Release asset ${asset.name} changed during upload recovery`);
            }
            if (github.runUrl) await github.verifyTag(tag, commit);
            await github.deleteAsset(starterId);
        }
        if (github.runUrl) await github.verifyTag(tag, commit);
        await github.uploadAsset(id, asset);
    }

    const current = await github.releaseById(id);
    if (current.id !== id || current.tag_name !== tag || current.draft !== release.draft) {
        throw new Error(`Release tag or draft status changed for ${tag}`);
    }
    verifyReleaseMarker(current, github.runUrl);
    if ((await assetsToUpload(github, current, expected)).length > 0) {
        throw new Error(`Some assets are missing from the release for ${tag}`);
    }
    await github.verifyTag(tag, commit);
    if (current.draft) await github.publishDraft(current);
}

export function githubRepository(client, context, directory, source) {
    const repo = context.repo;
    const api = client.rest.repos;
    const runUrl = `${context.serverUrl}/${repo.owner}/${repo.repo}/actions/runs/${source?.runId ?? context.runId}`;
    const github = {
        runUrl: source && runUrl,
        async verifyTag(tag, commit) {
            if (source) await verifyPromotion(client, context);
            else await verifyAnnotation(client, repo, tag, commit);
        },
        async findRelease(tag) {
            const releases = await client.paginate(api.listReleases, { ...repo, per_page: 100 });
            const matches = releases.filter(release => release.tag_name === tag);
            if (matches.length > 1) throw new Error(`Multiple releases use ${tag}`);
            return matches[0];
        },
        async openDraft(tag, commit) {
            // A draft may be absent from the REST release list while GraphQL can find its ID.
            const existing = await findDraftCandidate(client, repo, tag);
            if (existing !== undefined) return { id: existing };
            await github.verifyTag(tag, commit);

            const body = `${schemaMarker}\n\n${configuration}\n\n[Server checks and JAR checksums](${runUrl})`;
            try {
                const { data } = await api.createRelease({
                    ...repo, tag_name: tag, target_commitish: commit, name: tag, body,
                    draft: true, generate_release_notes: true,
                });
                return data;
            } catch (error) {
                const errors = error.response?.data?.errors;
                if (error.status !== 422 || !Array.isArray(errors) || !errors.some(entry => entry.code === 'already_exists')) {
                    throw error;
                }
                const release = await github.findRelease(tag);
                if (release) return release;
                const id = await findDraftCandidate(client, repo, tag);
                if (id === undefined) throw error;
                return { id };
            }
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
            const { data } = await api.updateRelease({ ...repo, release_id: release.id, draft: false });
            if (data.draft !== false) throw new Error(`GitHub did not publish release ${release.id}`);
        },
    };
    return github;
}

async function findDraftCandidate(client, { owner, repo }, tag) {
    const query = `
        query ReleaseIds($owner: String!, $repo: String!, $cursor: String) {
            repository(owner: $owner, name: $repo) {
                releases(first: 100, after: $cursor) {
                    nodes { databaseId tagName }
                    pageInfo { hasNextPage endCursor }
                }
            }
        }`;
    let cursor = null;
    let id;
    do {
        const { repository } = await client.graphql(query, { owner, repo, cursor });
        const { nodes, pageInfo } = repository.releases;
        for (const release of nodes) {
            if (release?.tagName !== tag) continue;
            if (id !== undefined) throw new Error(`Multiple releases use ${tag}`);
            id = release.databaseId;
            if (!Number.isSafeInteger(id) || id < 1) throw new Error(`Missing release ID for ${tag}`);
        }
        if (pageInfo.hasNextPage && (!pageInfo.endCursor || pageInfo.endCursor === cursor)) {
            throw new Error('Missing next cursor while looking up releases');
        }
        cursor = pageInfo.hasNextPage ? pageInfo.endCursor : null;
    } while (cursor !== null);
    return id;
}

export async function publish({ github, context, directory = 'verified' }) {
    const { TAG, TESTED_COMMIT, RELEASE_VERSION } = process.env;
    if (TAG !== `v${RELEASE_VERSION}`) throw new Error('Validated release version does not match the tag');
    const expected = await prepareDownloadedArtifacts(await readAdapters(), directory, RELEASE_VERSION, { requireManifest: true });
    const { artifacts } = JSON.parse(await readFile(join(directory, manifestName), 'utf8'));
    verifyQualification(process.env.SHARECONTROL_QUALIFICATION, TESTED_COMMIT, RELEASE_VERSION, artifacts);
    const source = await verifyPromotion(github, context);
    await verifyDownloads(directory, source, TESTED_COMMIT, RELEASE_VERSION);
    await publishPreparedRelease(githubRepository(github, context, directory, source), TAG, TESTED_COMMIT, expected);
}
