import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { authorize, promote, recordApproval, selectCandidate, summarize } from '../promotion.mjs';
import { evidence, file, identity, jar, line, manifest, report } from './candidate.mjs';

export const hash = bytes => createHash('sha256').update(bytes).digest('hex');
export const dispatcher = 'e'.repeat(40);
export const secret = 'SHARECONTROL_QUALIFICATION_B64';

export async function rehearsal(t, { candidate = identity, original } = {}) {
    const root = await mkdtemp(join(tmpdir(), 'promotion-'));
    const directory = join(root, 'verified');
    await mkdir(directory);
    const saved = { ...process.env };
    t.after(async () => {
        for (const key of [secret, 'GITHUB_RUN_ATTEMPT', 'APPROVAL_ARTIFACT_ID']) {
            if (saved[key] === undefined) delete process.env[key];
            else process.env[key] = saved[key];
        }
        await rm(root, { recursive: true, force: true });
    });
    process.env.GITHUB_RUN_ATTEMPT = '1';
    delete process.env[secret];
    delete process.env.APPROVAL_ARTIFACT_ID;

    let input;
    let taggedAt = '2026-01-02T03:04:05Z';
    if (original) {
        taggedAt = (await readFile(join(original, 'tagger-date.txt'), 'utf8')).trim();
        input = await readFile(join(original, 'qualification.json'));
        candidate = JSON.parse(await readFile(join(original, 'source.json')));
        for (const name of [file, file + '.evidence.json', file + '.manifest.json']) {
            await writeFile(join(directory, name), await readFile(join(original, name)));
        }
    } else {
        const files = [];
        for (const [name, bytes] of [
            [file, jar],
            [file + '.evidence.json', Buffer.from(JSON.stringify({ ...evidence, source: candidate }))],
            [file + '.manifest.json', manifest],
        ]) {
            await writeFile(join(directory, name), bytes);
            files.push({ name, id: files.length + 1, size: bytes.length, expiresAt: '2099-01-01T00:00:00Z', sha256: hash(bytes) });
        }
        candidate = { ...candidate, artifacts: files };
        input = Buffer.from(JSON.stringify({ ...report, commit: candidate.commit, source: candidate }));
    }
    const source = candidate;
    const qualification = JSON.parse(input);
    const tag = 'v' + qualification.version;
    const repository = { full_name: source.repository, default_branch: 'release' };
    const branch = { name: 'release', protected: true, commit: { sha: dispatcher } };
    const context = {
        eventName: 'workflow_dispatch', ref: 'refs/heads/release', sha: dispatcher,
        repo: { owner: 'h1karo', repo: 'sharecontrol' }, serverUrl: 'https://github.com', runId: 1,
        payload: { repository, inputs: { candidate: source.tag } },
    };
    const producer = {
        id: source.runId, workflow_id: source.workflowId, path: source.workflow, run_attempt: 1,
        event: 'push', head_branch: source.tag, head_sha: source.commit, repository, head_repository: repository,
        conclusion: 'success', status: 'completed',
    };
    const inventory = source.artifacts.map(row => ({
        name: row.name, id: row.id, size_in_bytes: row.size, expires_at: row.expiresAt,
        digest: 'sha256:' + row.sha256, expired: false,
    }));
    const records = new Map();
    const actions = {
        getWorkflow: async () => ({ data: { id: source.workflowId, path: source.workflow } }),
        listWorkflowRuns: async params => {
            assert.equal(params.branch, source.tag);
            assert.equal(params.event, 'push');
            assert.equal(params.workflow_id, 'release.yml');
            return { data: { total_count: 1, workflow_runs: [producer] } };
        },
        getWorkflowRun: async () => ({ data: producer }),
        async listWorkflowRunArtifacts({ run_id }) {
            const artifacts = run_id === context.runId ? records.get(run_id) ?? [] : inventory;
            return { data: { total_count: artifacts.length, artifacts } };
        },
    };
    const writes = [];
    const refs = new Map([['tags/' + source.tag, { type: 'tag', sha: source.tagObject }]]);
    const objects = new Map([[source.tagObject, {
        sha: source.tagObject, tag: source.tag, message: line, tagger: { date: taggedAt },
        object: { type: 'commit', sha: source.commit },
    }]]);
    const git = {
        async getRef({ ref }) {
            const object = ref === 'heads/release' ? { type: 'commit', sha: branch.commit.sha } : refs.get(ref);
            if (!object) throw Object.assign(new Error('Missing ref'), { status: 404 });
            return { data: { ref: 'refs/' + ref, object } };
        },
        async getTag({ tag_sha }) { return { data: objects.get(tag_sha) }; },
        async createTag({ tag: name, object, type, message, tagger }) {
            writes.push('object');
            assert.equal(tagger.date, taggedAt);
            const input = [
                'object ' + object, 'type ' + type, 'tag ' + name,
                `tagger ${tagger.name} <${tagger.email}> ${Date.parse(tagger.date) / 1000} +0000`, '', message,
            ].join('\n');
            // Ask Git for the canonical ID, without writing any object or ref.
            const sha = execFileSync('git', ['hash-object', '-t', 'tag', '--stdin'], {
                cwd: directory, input, encoding: 'utf8',
            }).trim();
            const data = { sha, tag: name, object: { type, sha: object }, message };
            objects.set(sha, data);
            return { data };
        },
        async createRef({ ref, sha }) {
            writes.push('ref');
            assert.equal(ref, `refs/tags/${tag}`);
            if (refs.has('tags/' + tag)) throw new Error('ref collision');
            refs.set('tags/' + tag, { type: 'tag', sha });
        },
    };
    const releases = [];
    const assets = [];
    const previous = [{ path: source.workflow, sha: 'a'.repeat(40), type: 'file' }];
    const current = [...previous, { path: '.github/workflows/promote-rc.yml', sha: dispatcher, type: 'file' }];
    const repos = {
        get: async () => ({ data: repository }),
        getBranch: async () => ({ data: branch }),
        getContent: async ({ ref }) => ({ data: ref === dispatcher ? current : previous }),
        compareCommitsWithBasehead: async () => ({ data: { merge_base_commit: { sha: source.commit } } }),
        listReleases() {}, listReleaseAssets() {},
        async createRelease(params) {
            writes.push('draft');
            assert.equal(params.generate_release_notes, true);
            assert.equal(params.target_commitish, source.commit);
            const data = { ...params, target_commitish: 'release', prerelease: false, id: 1, body: params.body + '\n\nGenerated notes' };
            releases.push(data);
            return { data };
        },
        async getRelease() { return { data: releases[0] }; },
        async uploadReleaseAsset({ name, data }) {
            writes.push('upload ' + name);
            assets.push({ name, state: 'uploaded', size: data.length, digest: 'sha256:' + hash(data) });
        },
        async updateRelease({ draft }) {
            writes.push('publish');
            releases[0].draft = draft;
            return { data: structuredClone({ ...releases[0], assets }) };
        },
    };
    const github = {
        rest: { git, repos, actions },
        paginate: async method => method === repos.listReleases ? releases : assets,
        graphql: async () => ({ repository: { releases: { nodes: [], pageInfo: {} } } }),
    };
    const summary = [];
    const core = { summary: {} };
    for (const method of ['addHeading', 'addLink', 'addCodeBlock', 'addRaw', 'write']) {
        core.summary[method] = (...parts) => { summary.push(...parts); return core.summary; };
    }
    let selection;
    const select = async () => {
        if (selection) context.runId++;
        selection = await selectCandidate(github, context);
        await summarize(github, context, core, selection, directory);
        return selection;
    };
    const publish = () => promote(github, context, selection, directory);
    const run = async (value = input) => {
        process.env[secret] = Buffer.from(value).toString('base64');
        await authorize(github, context, selection);
        if (process.env.GITHUB_RUN_ATTEMPT === '1' && !records.has(context.runId)) {
            const temp = await mkdtemp(join(root, 'receipt-'));
            await recordApproval(github, context, selection, directory, temp);
            const name = 'promotion-object.txt';
            const bytes = await readFile(join(temp, name));
            assert.match(bytes.toString(), /^[a-f0-9]{64}\n$/u);
            await assert.rejects(readFile(join(directory, name)), { code: 'ENOENT' });
            process.env.APPROVAL_ARTIFACT_ID = String(context.runId + 100);
            records.set(context.runId, [{
                id: context.runId + 100, name, size_in_bytes: bytes.length, digest: 'sha256:' + hash(bytes),
                expired: false, expires_at: '2099-01-01T00:00:00Z',
                workflow_run: { id: context.runId, head_sha: context.sha },
            }]);
        }
        return publish();
    };
    return {
        select, publish, run, summary, records, github, context, source, tag, branch, previous, current, directory,
        qualification, producer, actions, inventory, objects, refs, git, repos, releases, assets, writes,
    };
}
