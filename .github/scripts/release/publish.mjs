import { execFile } from 'node:child_process';
import { createHash } from 'node:crypto';
import { createWriteStream } from 'node:fs';
import { mkdir, mkdtemp, readdir, readFile, rm, rmdir, writeFile } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { pipeline } from 'node:stream/promises';
import { pathToFileURL } from 'node:url';
import { promisify } from 'node:util';
import { readAdapters } from '../../../scripts/release/adapters.mjs';

const run = promisify(execFile);
const verifiedArtifactName = /^verified-(.+)-([1-9][0-9]*)-([0-9a-f]{64})$/u;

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

function releaseAssets(jarName, testedSha256, jar, checksum) {
    const checksumName = `${jarName}.sha256`;
    if (sha256(jar) !== testedSha256) {
        throw new Error(`${jarName} does not match the server-tested SHA-256 ${testedSha256}`);
    }
    const expected = `${testedSha256} *${jarName}\n`;
    if (!checksum.equals(Buffer.from(expected))) {
        throw new Error(`${checksumName} does not match the verified JAR`);
    }

    return [
        { name: jarName, bytes: jar, contentType: 'application/java-archive' },
        { name: checksumName, bytes: checksum, contentType: 'text/plain' },
    ];
}

function selectVerifiedArtifacts(adapters, artifacts, runAttempt) {
    // Rerunning failed jobs can reuse successful verifications from an earlier attempt of this run.
    const available = [];
    for (const artifact of artifacts) {
        const match = verifiedArtifactName.exec(artifact.name);
        if (!match || artifact.expired || Number(match[2]) > runAttempt) {
            continue;
        }
        const [, adapterId, attempt, testedSha256] = match;
        available.push({ id: artifact.id, adapterId, attempt: Number(attempt), testedSha256 });
    }

    return adapters.map(({ id, jar }) => {
        const candidates = available.filter(artifact => artifact.adapterId === id);
        candidates.sort((first, second) => second.attempt - first.attempt);
        const [newest, next] = candidates;
        if (!newest) {
            throw new Error(`No verified artifact for adapter ${id} in this workflow run`);
        }
        if (next?.attempt === newest.attempt) {
            throw new Error(`Multiple verified artifacts for adapter ${id} in attempt ${newest.attempt}`);
        }
        if (!Number.isSafeInteger(newest.id) || newest.id < 1) {
            throw new Error(`Invalid artifact ID for adapter ${id} in attempt ${newest.attempt}`);
        }
        return { id: newest.id, jar, testedSha256: newest.testedSha256 };
    });
}

export async function publishVerifiedRelease(github, tag, commit, adapters, runAttempt) {
    const selected = selectVerifiedArtifacts(adapters, await github.listRunArtifacts(), runAttempt);
    const assets = [];
    for (const { id, jar, testedSha256 } of selected) {
        const files = await github.downloadVerifiedArtifact(id, jar);
        assets.push(...releaseAssets(jar, testedSha256, files.jar, files.checksum));
        console.log(`Verified ${jar} with server-tested SHA-256 ${testedSha256}`);
    }
    await publishRelease(github, tag, commit, assets);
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
        if (matches.length !== 1 || existing.state !== 'uploaded' || existing.size !== asset.bytes.length ||
            !(await github.downloadAsset(existing.id)).equals(asset.bytes)) {
            throw new Error(`SHA-256 conflict for existing release asset ${asset.name}`);
        }
    }
    return pending;
}

export async function publishRelease(github, tag, commit, assets) {
    await github.verifyTag(tag, commit);
    let release = await github.findRelease(tag);
    if (!release) {
        await github.createDraft(tag, commit);
        release = await github.findRelease(tag);
        if (!release?.draft) {
            throw new Error(`Could not find the draft release for ${tag}`);
        }
    }

    // Check every existing managed asset before deleting a failed upload or adding a missing asset.
    const pending = await assetsToUpload(github, release, assets);
    for (const { asset, starterId } of pending) {
        if (starterId !== undefined) {
            const current = await github.assetInfo(starterId);
            if (current.name !== asset.name || !isEmptyStarter(current)) {
                throw new Error(`Release asset ${asset.name} changed during upload recovery`);
            }
            await github.deleteAsset(starterId);
        }
        await github.uploadAsset(release.id, asset);
    }
    if (pending.length > 0 && (await assetsToUpload(github, release, assets)).length > 0) {
        throw new Error(`Some assets are missing from the release for ${tag}`);
    }

    if (release.draft) {
        await github.verifyTag(tag, commit);
        await github.publishDraft(release.id);
    }
}

export function githubRepository(repository, token, runId, artifactDirectory) {
    const apiBase = `https://api.github.com/repos/${repository}`;
    const uploadsBase = `https://uploads.github.com/repos/${repository}`;

    async function request(url, options = {}) {
        const response = await fetch(url, {
            ...options,
            headers: {
                accept: 'application/vnd.github+json',
                authorization: `Bearer ${token}`,
                'x-github-api-version': '2022-11-28',
                ...options.headers,
            },
            redirect: options.method ? 'error' : 'follow',
            signal: AbortSignal.timeout(120_000),
        });
        if (!response.ok) {
            throw new Error(`GitHub ${options.method ?? 'GET'} ${new URL(url).pathname} failed (HTTP ${response.status})`);
        }
        return response;
    }

    async function json(path, options) {
        return (await request(`${apiBase}${path}`, options)).json();
    }

    async function list(path, collection) {
        const items = [];
        for (let page = 1; ; page += 1) {
            const result = await json(`${path}?per_page=100&page=${page}`);
            const batch = collection ? result[collection] : result;
            items.push(...batch);
            if (batch.length < 100) {
                return items;
            }
        }
    }

    return {
        async listRunArtifacts() {
            return list(`/actions/runs/${runId}/artifacts`, 'artifacts');
        },

        async downloadVerifiedArtifact(artifactId, jarName) {
            const response = await request(`${apiBase}/actions/artifacts/${artifactId}/zip`);
            if (!response.body) {
                throw new Error(`Artifact ${artifactId} ZIP response has no body`);
            }
            await mkdir(artifactDirectory, { recursive: true });
            const scratch = await mkdtemp(join(artifactDirectory, 'publish-'));
            const archive = join(scratch, `artifact-${artifactId}.zip`);
            const checksumName = `${jarName}.sha256`;
            try {
                await pipeline(response.body, createWriteStream(archive, { flags: 'wx' }));
                const { stdout } = await run('unzip', ['-Z1', archive]);
                const entries = stdout.split(/\r?\n/u).sort();
                if (entries.length !== 3 || entries[0] !== '' || entries[1] !== jarName || entries[2] !== checksumName) {
                    throw new Error(`Artifact ${artifactId} must contain exactly ${jarName} and ${checksumName}`);
                }
                // Stream each member to stdout so archives cannot write filesystem paths.
                const { stdout: jar } = await run('unzip', ['-p', archive, jarName], {
                    encoding: 'buffer', maxBuffer: 2 * 1024 ** 3,
                });
                const { stdout: checksum } = await run('unzip', ['-p', archive, checksumName], { encoding: 'buffer' });
                return { jar, checksum };
            } finally {
                await rm(archive, { force: true });
                await rmdir(scratch);
            }
        },

        async verifyTag(tag, commit) {
            const ref = await json(`/git/ref/tags/${tag}`);
            let object = ref.object;
            while (object.type === 'tag') {
                ({ object } = await json(`/git/tags/${object.sha}`));
            }
            if (ref.ref !== `refs/tags/${tag}` || object.type !== 'commit' || object.sha !== commit) {
                throw new Error(`Remote tag ${tag} does not point to the verified commit ${commit}`);
            }
        },

        async findRelease(tag) {
            // The authenticated list includes drafts.
            const matches = (await list('/releases')).filter(release => release.tag_name === tag);
            if (matches.length > 1) {
                throw new Error(`Multiple releases use ${tag}`);
            }
            return matches[0];
        },

        async createDraft(tag, commit) {
            const runUrl = `https://github.com/${repository}/actions/runs/${runId}`;
            await run('gh', [
                'release', 'create', tag, '--repo', repository, '--verify-tag',
                '--draft', '--target', commit, '--title', tag,
                '--notes', `See the [verification run](${runUrl}) for server startup checks and JAR SHA-256 digests.`,
            ]);
        },

        async listAssets(releaseId) {
            return list(`/releases/${releaseId}/assets`);
        },

        async assetInfo(assetId) {
            return json(`/releases/assets/${assetId}`);
        },

        async deleteAsset(assetId) {
            await request(`${apiBase}/releases/assets/${assetId}`, { method: 'DELETE' });
        },

        async downloadAsset(assetId) {
            const response = await request(`${apiBase}/releases/assets/${assetId}`, {
                headers: { accept: 'application/octet-stream' },
            });
            return Buffer.from(await response.arrayBuffer());
        },

        async uploadAsset(releaseId, asset) {
            const query = new URLSearchParams({ name: asset.name });
            const response = await request(`${uploadsBase}/releases/${releaseId}/assets?${query}`, {
                method: 'POST',
                headers: { 'content-type': asset.contentType },
                body: asset.bytes,
            });
            await response.json();
        },

        async publishDraft(releaseId) {
            const published = await json(`/releases/${releaseId}`, {
                method: 'PATCH',
                headers: { 'content-type': 'application/json' },
                body: JSON.stringify({ draft: false }),
            });
            if (published.draft !== false) {
                throw new Error(`GitHub did not publish release ${releaseId}`);
            }
        },
    };
}

async function main([tag, artifactDirectory]) {
    if (!/^v([3-9]|[1-9][0-9]+)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$/u.test(tag ?? '') || !artifactDirectory) {
        throw new Error('Usage: node .github/scripts/release/publish.mjs vX.Y.Z <artifact-directory> (major version 3 or higher)');
    }
    const { GITHUB_REPOSITORY: repository, GH_TOKEN: token, GITHUB_RUN_ID: runId, GITHUB_RUN_ATTEMPT: attempt } = process.env;
    if (!/^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/u.test(repository ?? '') || !token ||
        !/^[1-9][0-9]*$/u.test(runId ?? '') || !/^[1-9][0-9]*$/u.test(attempt ?? '') ||
        !Number.isSafeInteger(Number(attempt))) {
        throw new Error('GITHUB_REPOSITORY, GH_TOKEN, GITHUB_RUN_ID and GITHUB_RUN_ATTEMPT are required');
    }

    const [adapters, { stdout }] = await Promise.all([
        readAdapters(),
        run('git', ['rev-parse', 'HEAD^{commit}']),
    ]);
    const github = githubRepository(repository, token, runId, resolve(artifactDirectory));
    await publishVerifiedRelease(github, tag, stdout.trim(), adapters, Number(attempt));
    console.log(`Release ${tag} verified with ${adapters.length} adapter JAR(s)`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
    main(process.argv.slice(2)).catch(error => {
        console.error(error.message);
        process.exitCode = 1;
    });
}
