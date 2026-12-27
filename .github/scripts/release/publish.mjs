import { createHash } from 'node:crypto';
import { readdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { isDeepStrictEqual } from 'node:util';
import { prepareManifest, verifiedArtifact } from './manifest.mjs';
import { configuration, verifyAnnotation, verifyConfiguration } from './qualification.mjs';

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
    // GitHub ignores target_commitish when a tag exists. Verify the live annotation instead.
    if (runUrl && (release.name !== release.tag_name ||
        typeof release.draft !== 'boolean' || release.prerelease !== false ||
        !release.body?.includes(`[Server checks and JAR checksums](${runUrl})`))) {
        throw new Error('Release does not match the selected candidate');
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

async function assetsToUpload(github, release, expectedAssets, remoteAssets) {
    remoteAssets ??= await github.listAssets(release.id);
    if (release.draft || github.runUrl) {
        const expectedNames = new Set(expectedAssets.map(asset => asset.name));
        for (const { name } of remoteAssets) {
            if ((github.runUrl || /\.(?:jar|sha256)$/iu.test(name) || name.toLowerCase() === manifestName) && !expectedNames.has(name)) {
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

async function verifyRemainingAssets(github, release, expected, remaining = []) {
    if (!isDeepStrictEqual(await assetsToUpload(github, release, expected), remaining)) {
        throw new Error(`Some assets are missing or changed for ${release.tag_name}`);
    }
}

function verifyTarget(github, release, tag, target) {
    if (release.id !== target.id || release.tag_name !== tag || release.draft !== target.draft) {
        throw new Error('Release or draft status changed during promotion');
    }
    verifyReleaseMarker(release, github.runUrl);
}

async function verifyLiveRelease(github, tag, target) {
    const current = await github.releaseById(target.id);
    verifyTarget(github, current, tag, target);
    await verifyRemainingAssets(github, current, target.expected, target.remaining);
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
    if (github.runUrl && !release.draft && pending.length) throw new Error('Incomplete published release');
    await github.verifyTag(tag, commit);
    for (const [index, { asset, starterId }] of pending.entries()) {
        const target = { id, draft: true, expected, remaining: pending.slice(index) };
        if (starterId !== undefined) {
            if (github.runUrl) await github.verifyTag(tag, commit, target);
            const current = await github.assetInfo(starterId);
            if (current.name !== asset.name || !isEmptyStarter(current)) {
                throw new Error(`Release asset ${asset.name} changed during upload recovery`);
            }
            await github.deleteAsset(starterId);
            target.remaining[0] = { asset };
        }
        if (github.runUrl) await github.verifyTag(tag, commit, target);
        await github.uploadAsset(id, asset);
    }

    const current = await github.releaseById(id);
    if (current.id !== id || current.tag_name !== tag || current.draft !== release.draft) {
        throw new Error(`Release tag or draft status changed for ${tag}`);
    }
    verifyReleaseMarker(current, github.runUrl);
    await verifyRemainingAssets(github, current, expected);
    await github.verifyTag(tag, commit, { id, draft: current.draft, expected });
    if (current.draft) await github.publishDraft(current, expected);
}

export function githubRepository(client, context, directory, promotion) {
    const repo = context.repo;
    const api = client.rest.repos;
    const runUrl = `${context.serverUrl}/${repo.owner}/${repo.repo}/actions/runs/${promotion?.source.runId ?? context.runId}`;
    const github = {
        runUrl: promotion && runUrl,
        async verifyTag(tag, commit, target) {
            if (!promotion) return verifyAnnotation(client, repo, tag, commit);
            await promotion.verifySource();
            // The long producer audit may have outlived the previous asset list.
            if (target) await verifyLiveRelease(github, tag, target);
            await promotion.verifyRefs();
        },
        async findRelease(tag) {
            const releases = await client.paginate(api.listReleases, { ...repo, per_page: 100 });
            const matches = releases.filter(release => release.tag_name === tag);
            if (matches.length > 1) throw new Error(`Multiple releases use ${tag}`);
            return matches[0];
        },
        async requireUnusedName(tag) {
            await promotion.verifySource();
            if (await github.findRelease(tag) || await findDraftCandidate(client, repo, tag) !== undefined) {
                throw new Error('Release already exists without the expected stable tag');
            }
            await promotion.verifyRefs();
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
        async publishDraft({ id, tag_name: tag }, expected) {
            try {
                const { data } = await api.updateRelease({ ...repo, release_id: id, draft: false });
                if (!promotion) {
                    if (data.draft !== false) throw new Error(`GitHub did not publish release ${id}`);
                    return;
                }
                // Publication may have succeeded. From here on only inspect the result.
                const target = { id, draft: false, expected };
                verifyTarget(github, data, tag, target);
                if (!Array.isArray(data.assets) || (await assetsToUpload(github, data, expected, data.assets)).length) {
                    throw new Error('Incomplete publication response');
                }
                await verifyLiveRelease(github, tag, target);
                await promotion.verifyRefs();
            } catch (error) {
                if (!promotion) throw error;
                throw new Error(`Publication may have completed. Reconcile release ${id}, its assets and refs manually.`);
            }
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
