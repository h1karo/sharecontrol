import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';
import { checkPackagedConfiguration } from '../../../scripts/release/configuration.mjs';
import { getFloorJar, paperFloor, paperRuntime, releaseBuilds } from '../../../scripts/release/paper-server.mjs';
import { candidateVersion, prepareTag, verifyDownloads } from './candidate.mjs';
import { authorize, promote, recordApproval, selectCandidate, summarize } from './promotion.mjs';
import { prepareManifest, verifiedArtifact } from './manifest.mjs';
import { verifyQualification, verifyConfiguration } from './qualification.mjs';

const line = 'Configuration: current 1, supported 1';
const commit = 'a'.repeat(40);
const file = 'ShareControl-Paper26.3.jar';
const jar = Buffer.from('sample');
const version = '3.0.0';
const identity = {
    repository: 'h1karo/sharecontrol', workflow: '.github/workflows/release.yml', workflowId: 7,
    runId: 456, attempt: 1, tag: 'v3.0.0-rc.1', tagObject: 'c'.repeat(40), commit,
};
const environment = { minecraftVersion: '26.3', platform: { type: 'paper', version: '273' }, javaRuntime: '25.0.5.1+2-LTS' };
const evidence = {
    source: identity, servers: [{ ...paperFloor, latest: true }],
    file, version, testedEnvironments: [environment], sha256: createHash('sha256').update(jar).digest('hex'),
};
const artifact = verifiedArtifact(version, { id: 'paper', jar: file, java: 25, versions: ['26.3'] }, evidence, jar);
const checks = [
    'installation', 'mining', 'structures', 'profiles', 'recovery', 'transfers', 'production',
    'locales', 'updates', 'lifecycle', 'performance',
];
const result = {
    file, sha256: evidence.sha256, testedEnvironments: [environment], failures: [], exclusions: [],
    gates: Object.fromEntries(checks.map(name => [name, { status: 'pass', evidence: `run/${name}.log` }])),
};
const report = { commit, version, results: [result] };

test('requires complete results for the tested commit, JAR and runtime', () => {
    const verify = input => verifyQualification(JSON.stringify(input), commit, version, [artifact]);
    verify(report);
    assert.throws(() => verify({ ...report, logs: 'é'.repeat(25000) }), /48 KiB/);
    for (const change of [
        { commit: 'b'.repeat(40) }, { version: '3.0.1' }, { results: [] }, { results: [result, result] },
    ]) assert.throws(() => verify({ ...report, ...change }));
    for (const change of [
        { file: 'other.jar' }, { sha256: '0'.repeat(64) }, { failures: ['lost profile'] }, { exclusions: null },
        { testedEnvironments: [{ ...environment, platform: { type: 'paper', version: '274' } }] },
        { testedEnvironments: [{ ...environment, javaRuntime: '26' }] },
    ]) assert.throws(() => verify({ ...report, results: [{ ...result, ...change }] }));
    for (const gate of checks) {
        for (const value of [undefined, { status: 'skip', evidence: 'log' }, { status: 'pass', evidence: ' ' }]) {
            const gates = { ...result.gates, [gate]: value };
            assert.throws(() => verify({ ...report, results: [{ ...result, gates }] }), new RegExp(gate));
        }
    }
});

test('checks one numeric template version independently of YAML comments', () => {
    checkPackagedConfiguration('config-version: 1\n');
    checkPackagedConfiguration('# header\r\nconfig-version:   1  # schema for 3.x\r\n');
    for (const config of ['# config-version: 1', 'config-version: 2', 'config-version: "1"',
        'config-version: 1#text', 'config-version: 1\nconfig-version : 1']) {
        assert.throws(() => checkPackagedConfiguration(config), /configuration schema/);
    }
});

test('rejects missing, contradictory and duplicate declarations', () => {
    for (const message of ['', line.replace('supported 1', 'supported 2'), line + '\n' + line,
        line + '\n Configuration: current 2, supported 1–2']) {
        assert.throws(() => verifyConfiguration(message), /Configuration/);
    }
});

const hash = bytes => createHash('sha256').update(bytes).digest('hex');
const dispatcher = 'e'.repeat(40);
const secret = 'SHARECONTROL_QUALIFICATION_B64';

async function rehearsal(t, { candidate = identity, original } = {}) {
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
            [file + '.manifest.json', prepareManifest(version, [artifact])],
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

test('only the protected job can publish the pinned selection and read the private report', async () => {
    const yaml = await readFile(new URL('../../workflows/promote-rc.yml', import.meta.url), 'utf8');
    const [before, after] = yaml.split('\n  publish:\n');
    assert.match(before, /on:\n  workflow_dispatch:\n    inputs:\n      candidate:/u);
    assert.doesNotMatch(before, /\bpush:|pull_request:|workflow_call:|contents: write|secrets\.|environment:/u);
    assert.match(before, /group: promote-rc\n  cancel-in-progress: false/u);
    assert.match(before, /await summarize\(/u);
    assert.match(after, /needs: select\n/u);
    assert.match(after, /environment: release-qualification/u);
    assert.match(after, /contents: write\n      actions: read/u);
    assert.match(after, /needs\.select\.outputs\.selection/u);
    assert.match(after, /await authorize\([\s\S]+download-artifact@v8[\s\S]+await promote\(/u);
    assert.match(after, /await recordApproval\([\s\S]+upload-artifact@v7[\s\S]+await promote\(/u);
    assert.match(after, /APPROVAL_ARTIFACT_ID: \$\{\{ steps\.receipt\.outputs\.artifact-id \}\}/u);
    assert.match(after, /path: \$\{\{ runner\.temp \}\}\/promotion-object\.txt\n          archive: false\n          overwrite: false/u);
    assert.equal(after.match(/if: github\.run_attempt == '1'/gu).length, 2);
    assert.equal(after.match(/secrets\.SHARECONTROL_QUALIFICATION_B64/gu).length, 3);
    assert.doesNotMatch(yaml, /vars\.|\$\{\{\s*(?:github\.event\.)?inputs\.|gradlew/u);
    for (const job of [before, after]) {
        assert.match(job, /github\.repository == 'h1karo\/sharecontrol'/u);
        assert.match(job, /github\.ref == 'refs\/heads\/release' && github\.ref_protected/u);
        assert.match(job, /ref: \$\{\{ github\.sha \}\}\n          persist-credentials: false/u);
        assert.match(job, /run-id: \$\{\{ steps\.source\.outputs\.run \}\}/u);
        assert.match(job, /artifact-ids: \$\{\{ steps\.source\.outputs\.ids \}\}/u);
        assert.match(job, /skip-decompress: true\n          digest-mismatch: error/u);
    }
});

test('repeated qualification prepares the same release bytes as protected promotion', async t => {
    const { directory, source, qualification, assets, select, run } = await rehearsal(t);
    const sourceFile = join(directory, '..', 'source.json');
    const reportFile = join(directory, '..', 'report.json');
    await writeFile(sourceFile, JSON.stringify(source));
    await writeFile(reportFile, JSON.stringify(qualification));
    const cli = fileURLToPath(new URL('../../../qualification/report.mjs', import.meta.url));
    const args = [cli, directory, commit, version, '--source', sourceFile];
    const generate = () => execFileSync(process.execPath, args, { encoding: 'utf8', stdio: 'pipe' });

    const template = generate();
    const pending = JSON.parse(template);
    assert.deepEqual(pending.source, source);
    assert.deepEqual(pending.results, [{
        ...result, gates: Object.fromEntries(checks.map(name => [name, { status: 'pending', evidence: '' }])),
    }]);
    assert.equal(generate(), template);
    const accepted = execFileSync(process.execPath, [...args, reportFile], { encoding: 'utf8', stdio: 'pipe' });
    assert.ok(accepted.includes('Qualification-SHA256: ' + hash(JSON.stringify(qualification))));

    const checksum = Buffer.from(`${evidence.sha256} *${file}\n`);
    const manifest = await readFile(join(directory, 'sharecontrol-release.json'));
    assert.deepEqual(await readFile(join(directory, file + '.sha256')), checksum);
    assert.deepEqual(manifest, await readFile(join(directory, file + '.manifest.json')));
    await select();
    await run();
    assert.deepEqual(assets.map(asset => asset.digest), [jar, checksum, manifest].map(bytes => 'sha256:' + hash(bytes)));
});

test('only canonical release versions can identify a numbered candidate', async () => {
    const examples = await readFile(new URL('./fixtures/versions.txt', import.meta.url), 'utf8');
    for (const row of examples.trim().split(/\r?\n/u)) {
        const [kind, version] = row.split(' ');
        if (kind === 'candidate') assert.equal(candidateVersion('v' + version), version.split('-')[0]);
        const tag = 'v' + version + '-rc.12';
        if (kind === 'release') assert.equal(candidateVersion(tag), version);
        else assert.throws(() => candidateVersion(tag), /numbered/, tag);
    }
});

test('rejects invalid versions and ambiguous or non-manual dispatches', async t => {
    assert.equal(candidateVersion('v10.1.0-rc.12'), '10.1.0');
    for (const tag of ['v3.0.0', 'v3.0.0-rc.0', 'v03.0.0-rc.1', 'v2.0.0-rc.1', 'v3.0.0-rc.01',
        'v3.0.0-rc.1\n', ' v3.0.0-rc.1', 'v3.0.0-rc.1;exit', 'v3.0.0-rc.1/other', [identity.tag], undefined]) {
        assert.throws(() => candidateVersion(tag));
    }
    const { context, select, writes } = await rehearsal(t);
    const original = structuredClone(context);
    for (const change of [
        { eventName: 'push' }, { eventName: 'pull_request' }, { ref: 'refs/tags/release' }, { ref: 'refs/heads/test' },
        { repo: { owner: 'fork', repo: 'sharecontrol' } }, { payload: { ...original.payload, inputs: {} } },
        { payload: { ...original.payload, inputs: { candidate: identity.tag, target: 'v3.1.0' } } },
        { payload: { ...original.payload, inputs: { candidate: 'v3.0.0' } } },
    ]) {
        Object.assign(context, original, change);
        await assert.rejects(select(), /manual promotion|numbered/);
    }
    Object.assign(context, original);
    process.env.GITHUB_RUN_ATTEMPT = '2';
    await assert.rejects(select(), /Retry only/);
    assert.deepEqual(writes, []);
});

test('rejects ambiguous runs, incompatible workflows and a changed candidate before review', async t => {
    const { select, actions, producer, previous, current, refs, objects, branch, writes } = await rehearsal(t);
    const list = actions.listWorkflowRuns;
    for (const runs of [[], [producer, producer], [producer]]) {
        actions.listWorkflowRuns = async () => ({ data: { total_count: 2, workflow_runs: runs } });
        await assert.rejects(select(), /unambiguous/);
    }
    actions.listWorkflowRuns = list;
    const original = previous[0];
    previous[0] = { ...original, sha: 'b'.repeat(40) };
    await assert.rejects(select(), /modifies workflows/);
    previous[0] = original;
    current.pop();
    await assert.rejects(select(), /modifies workflows/);
    current.push({ path: '.github/workflows/promote-rc.yml', type: 'file', sha: dispatcher });
    branch.protected = false;
    await assert.rejects(select(), /protected default branch/);
    branch.protected = true;
    const ref = refs.get('tags/' + identity.tag);
    ref.type = 'commit';
    await assert.rejects(select(), /annotated/);
    ref.type = 'tag';
    const object = objects.get(ref.sha);
    object.message = '';
    await assert.rejects(select(), /Configuration/);
    object.message = line;
    ref.sha = 'b'.repeat(40);
    objects.set(ref.sha, { ...object, sha: ref.sha });
    await assert.rejects(select(), /another candidate/);
    assert.deepEqual(writes, []);
});

test('refusal and cancellation leave the stable name available for a later candidate on another commit', async t => {
    const first = await rehearsal(t);
    const selection = await first.select();
    assert.deepEqual(selection.source, first.source);
    assert.equal(selection.dispatcher, dispatcher);
    assert.ok(first.summary.includes('Promote v3.0.0-rc.1 to v3.0.0'));
    assert.ok(first.summary.includes(JSON.stringify(selection, null, 2)));
    assert.ok(first.summary.includes('https://github.com/h1karo/sharecontrol/actions/runs/456'));
    // The protected job never starts on rejection or cancellation.
    assert.deepEqual(first.writes, []);
    assert.equal(first.records.size, 0);
    assert.equal(first.refs.has('tags/v3.0.0'), false);
    const later = { ...identity, tag: 'v3.0.0-rc.2', tagObject: '1'.repeat(40), commit: 'b'.repeat(40), runId: 457 };
    const second = await rehearsal(t, { candidate: later });
    await second.select();
    await second.run();
    assert.equal(second.releases[0].tag_name, first.tag);
    assert.equal(second.objects.get(second.refs.get('tags/v3.0.0').sha).object.sha, later.commit);
    assert.equal(second.releases[0].draft, false);
});

test('requires a valid private report bound to the reviewed source, bytes, environments and gates before writes', async t => {
    const { select, publish, run, qualification, writes } = await rehearsal(t);
    await select();
    await assert.rejects(publish(), /Missing gameplay/);
    process.env[secret] = 'not base64';
    await assert.rejects(publish(), /encoding/);
    await assert.rejects(run('private contents'), { message: 'Invalid qualification JSON' });
    await assert.rejects(run(' '.repeat(36 * 1024)), /environment secret/);
    for (const mutate of [
        q => { q.commit = dispatcher; }, q => { q.version = '3.0.1'; }, q => { q.source.tag = 'v3.0.0-rc.2'; },
        q => { q.source.runId++; }, q => { q.source.artifacts[0].id++; }, q => { q.results[0].sha256 = '0'.repeat(64); },
        q => { q.results[0].failures.push('failed'); }, q => { delete q.results[0].exclusions; },
        q => { q.results[0].testedEnvironments[0].javaRuntime += '.1'; },
        q => { q.results[0].testedEnvironments[0].platform.version = '274'; },
        q => { q.results[0].testedEnvironments[0].minecraftVersion = 'unsupported'; },
        q => { q.results[0].gates.structures.status = 'pending'; },
    ]) {
        const changed = structuredClone(qualification);
        mutate(changed);
        await assert.rejects(run(JSON.stringify(changed)), /Qualification|failures|structures/);
    }
    assert.deepEqual(writes, []);
});

test('rechecks the dispatch, run, live ref, ancestry and exact artifact inventory after approval', async t => {
    const { select, run, source, tag, branch, context, actions, producer, inventory, repos, refs, objects, writes } = await rehearsal(t);
    await select();
    context.ref = 'refs/heads/topic';
    await assert.rejects(run(), /manual promotion/);
    context.ref = 'refs/heads/release';
    branch.commit.sha = commit;
    await assert.rejects(run(), /protected default branch/);
    branch.commit.sha = dispatcher;
    context.payload.inputs.candidate = tag;
    await assert.rejects(run(), /numbered/);
    context.payload.inputs.candidate = source.tag;
    for (const change of [
        { conclusion: 'failure' }, { status: 'in_progress' }, { head_branch: 'release' },
        { head_repository: { full_name: 'fork/repo' } }, { repository: { full_name: 'other/repo' } },
        { event: 'pull_request' }, { workflow_id: -1 }, { path: 'ci.yml' }, { run_attempt: 2 },
        { head_sha: dispatcher }, { id: -1 },
    ]) {
        actions.getWorkflowRun = async () => ({ data: { ...producer, ...change } });
        await assert.rejects(run(), /workflow run/);
    }
    actions.getWorkflowRun = async () => ({ data: producer });
    producer.id++;
    await assert.rejects(run(), /inventory changed/);
    producer.id--;
    const original = inventory[0];
    for (const change of [
        { expired: true }, { expires_at: '2000-01-01T00:00:00Z' }, { id: inventory[1].id }, { id: 101 },
        { digest: 'sha256:' + '0'.repeat(64) }, { size_in_bytes: 0 }, { name: inventory[1].name },
        { expires_at: '2098-01-01T00:00:00Z' }, { size_in_bytes: 123 },
    ]) {
        inventory[0] = { ...original, ...change };
        await assert.rejects(run(), /artifacts|inventory/);
    }
    inventory[0] = original;
    inventory.push(original);
    await assert.rejects(run(), /artifacts/);
    inventory.pop();
    const history = repos.compareCommitsWithBasehead;
    repos.compareCommitsWithBasehead = async () => ({ data: { merge_base_commit: { sha: 'old' } } });
    await assert.rejects(run(), /release history/);
    repos.compareCommitsWithBasehead = history;
    const ref = refs.get('tags/' + source.tag);
    ref.sha = 'b'.repeat(40);
    objects.set(ref.sha, { ...objects.get(source.tagObject), sha: ref.sha });
    await assert.rejects(run(), /inventory changed/);
    ref.sha = source.tagObject;
    objects.get(ref.sha).object.type = 'tag';
    await assert.rejects(run(), /tested commit/);
    assert.deepEqual(writes, []);
});

test('rejects altered downloads and conflicting companions before creating even a tag object', async t => {
    const { select, run, source, directory, writes } = await rehearsal(t);
    await select();
    await assert.rejects(verifyDownloads(directory, { ...source, runId: source.runId + 1 },
        source.commit, version), /another candidate/);
    for (const name of [file, file + '.evidence.json', file + '.manifest.json', file + '.sha256', 'sharecontrol-release.json']) {
        const path = join(directory, name);
        const original = await readFile(path);
        await writeFile(path, Buffer.alloc(original.length));
        await assert.rejects(run(), /bytes changed|Conflicting/);
        await writeFile(path, original);
    }
    await writeFile(join(directory, 'other'), 'unexpected');
    await assert.rejects(run(), /Unexpected file/);
    assert.deepEqual(writes, []);
});

test('does not occupy a stable ref over an existing release or draft, even one missing from REST', async t => {
    const { select, run, github, releases, tag, writes } = await rehearsal(t);
    await select();
    releases.push({ id: 1, tag_name: tag });
    await assert.rejects(run(), /already exists/);
    releases.pop();
    github.graphql = async () => ({ repository: { releases: { nodes: [{ databaseId: 1, tagName: tag }], pageInfo: {} } } });
    await assert.rejects(run(), /already exists/);
    assert.deepEqual(writes, []);
});

test('a conflicting draft during tag object creation leaves the stable name free', async t => {
    const { select, run, git, releases, refs, tag, writes } = await rehearsal(t);
    await select();
    const create = git.createTag;
    git.createTag = async params => {
        const response = await create(params);
        releases.push({ id: 2, tag_name: tag, draft: true });
        return response;
    };
    await assert.rejects(run(), /already exists/);
    assert.equal(refs.has('tags/' + tag), false);
    assert.deepEqual(writes, ['object']);
});

test('a stale release branch during the final draft lookup cannot occupy the stable name', async t => {
    const { select, run, github, branch, writes, tag, refs } = await rehearsal(t);
    await select();
    const lookup = github.graphql;
    github.graphql = async (...args) => {
        if (writes.includes('object')) branch.commit.sha = commit;
        return lookup(...args);
    };
    await assert.rejects(run(), /release branch/);
    assert.equal(refs.has('tags/' + tag), false);
    assert.deepEqual(writes, ['object']);
});

test('a draft created during the last producer inventory check leaves the stable name free', async t => {
    const { select, run, actions, releases, writes, tag, refs } = await rehearsal(t);
    await select();
    const list = actions.listWorkflowRunArtifacts;
    actions.listWorkflowRunArtifacts = async params => {
        if (!releases.length && writes.includes('object') && params.run_id === identity.runId) {
            releases.push({ id: 2, tag_name: tag, draft: true });
        }
        return list(params);
    };
    await assert.rejects(run(), /already exists/);
    assert.deepEqual(writes, ['object']);
    assert.equal(refs.has('tags/' + tag), false);
});

test('a branch advance during the last producer inventory check leaves the stable name free', async t => {
    const { select, run, actions, branch, writes, tag, refs } = await rehearsal(t);
    await select();
    const list = actions.listWorkflowRunArtifacts;
    actions.listWorkflowRunArtifacts = async params => {
        const response = await list(params);
        if (writes.includes('object') && params.run_id === identity.runId) branch.commit.sha = commit;
        return response;
    };
    await assert.rejects(run(), /release branch|protected default branch/);
    assert.equal(refs.has('tags/' + tag), false);
    assert.deepEqual(writes, ['object']);
});

test('stops on a colliding ref and never overwrites it on retry', async t => {
    const { select, run, git, refs, tag, writes } = await rehearsal(t);
    await select();
    const create = git.createRef;
    const conflict = { type: 'commit', sha: dispatcher };
    git.createRef = async params => {
        refs.set('tags/' + tag, conflict);
        return create(params);
    };
    await assert.rejects(run(), /ref collision/);
    process.env.GITHUB_RUN_ATTEMPT = '2';
    await assert.rejects(run(), /annotated/);
    assert.deepEqual(writes, ['object', 'ref']);
    assert.equal(refs.get('tags/' + tag), conflict);
});

test('rechecks the branch between tag object and ref, then the exact object before opening a draft', async t => {
    const { select, run, branch, git, tag, refs, objects, writes } = await rehearsal(t);
    await select();
    const createTag = git.createTag;
    git.createTag = async params => {
        const response = await createTag(params);
        branch.commit.sha = commit;
        return response;
    };
    await assert.rejects(run(), /protected default branch/);
    assert.deepEqual(writes, ['object']);
    assert.equal(refs.has('tags/' + tag), false);
    git.createTag = createTag;
    branch.commit.sha = dispatcher;
    const createRef = git.createRef;
    git.createRef = async params => {
        await createRef(params);
        const replacement = 'b'.repeat(40);
        objects.set(replacement, { ...objects.get(params.sha), sha: replacement });
        refs.get('tags/' + tag).sha = replacement;
    };
    await assert.rejects(run(), /tag object changed/);
    assert.deepEqual(writes, ['object', 'object', 'ref']);
});

test('a same-message replacement cannot stand in for the tag object created on a lost response', async t => {
    const { select, run, git, refs, objects, tag, writes } = await rehearsal(t);
    await select();
    const create = git.createRef;
    git.createRef = async params => {
        await create(params);
        throw new Error('lost response');
    };
    await assert.rejects(run(), /lost response/);
    const ref = refs.get('tags/' + tag);
    const original = objects.get(ref.sha);
    ref.sha = 'b'.repeat(40);
    objects.set(ref.sha, { ...original, sha: ref.sha });
    process.env.GITHUB_RUN_ATTEMPT = '2';
    await assert.rejects(run(), /tag object changed/);
    process.env.GITHUB_RUN_ATTEMPT = '1';
    await select();
    await assert.rejects(run(), /tag object changed/);
    assert.deepEqual(writes, ['object', 'ref']);
});

test('a lost tag object response without a ref requires a new dispatch even for the same report', async t => {
    const { select, run, git, qualification, objects, writes } = await rehearsal(t);
    await select();
    const create = git.createTag;
    git.createTag = async params => {
        await create(params);
        throw new Error('lost object response');
    };
    await assert.rejects(run(), /lost object response/);
    git.createTag = create;
    const object = [...objects.keys()].at(-1);
    const changed = structuredClone(qualification);
    changed.results[0].gates.mining.evidence = 'different evidence';
    changed.results[0].exclusions.push('changed exclusion');
    process.env.GITHUB_RUN_ATTEMPT = '2';
    await assert.rejects(run(JSON.stringify(changed)), /new dispatch/);
    await assert.rejects(run(), /new dispatch/);
    assert.deepEqual(writes, ['object']);
    process.env.GITHUB_RUN_ATTEMPT = '1';
    await select();
    assert.equal(await run(), object);
});

test('requires a single matching approval record before the first Git write and on retries', async t => {
    const { select, run, publish, actions, git, records, context, writes } = await rehearsal(t);
    const selection = await select();
    const list = actions.listWorkflowRunArtifacts;
    actions.listWorkflowRunArtifacts = async params => params.run_id === context.runId
        ? { data: { total_count: 0, artifacts: [] } } : list(params);
    await assert.rejects(run(), /approval record/);
    assert.deepEqual(writes, []);
    actions.listWorkflowRunArtifacts = list;
    const [record] = records.get(context.runId);
    records.set(context.runId, [{ ...record, id: record.id + 1 }]);
    await assert.rejects(publish(), /approval record/);
    records.set(context.runId, [record]);
    assert.deepEqual(writes, []);
    const createRef = git.createRef;
    git.createRef = async params => {
        await createRef(params);
        throw new Error('lost ref response');
    };
    await assert.rejects(publish(), /lost ref response/);
    process.env.GITHUB_RUN_ATTEMPT = '2';
    await assert.rejects(recordApproval(null, context, selection), /Cannot replace/);
    for (const changed of [[], [record, record], [{ ...record, digest: 'sha256:' + '0'.repeat(64) }],
        [{ ...record, name: 'other.txt' }], [{ ...record, expired: true }],
        [{ ...record, workflow_run: { id: context.runId, head_sha: commit } }],
        [{ ...record, workflow_run: { id: 2, head_sha: context.sha } }]]) {
        records.set(context.runId, changed);
        await assert.rejects(run(), /approval record/);
        assert.deepEqual(writes, ['object', 'ref']);
    }
});

test('a replaced receipt while resuming a failed publication prevents any further write', async t => {
    const { select, run, git, context, actions, records, writes } = await rehearsal(t);
    await select();
    const create = git.createRef;
    git.createRef = async params => {
        await create(params);
        throw new Error('lost ref response');
    };
    await assert.rejects(run(), /lost ref response/);
    process.env.GITHUB_RUN_ATTEMPT = '2';
    const list = actions.listWorkflowRunArtifacts;
    let reads = 0;
    actions.listWorkflowRunArtifacts = async params => {
        if (params.run_id === context.runId && ++reads === 2) records.get(context.runId)[0].id++;
        return list(params);
    };
    await assert.rejects(run(), /approval record/);
    assert.deepEqual(writes, ['object', 'ref']);
});

test('a job retry cannot change even the original formatting of the approved report', async t => {
    const { select, run, git, qualification, writes } = await rehearsal(t);
    await select();
    const create = git.createRef;
    git.createRef = async params => {
        await create(params);
        throw new Error('lost ref response');
    };
    await assert.rejects(run(), /lost ref response/);
    process.env.GITHUB_RUN_ATTEMPT = '2';
    await assert.rejects(run(JSON.stringify(qualification, null, 2)), /approval record/);
    assert.deepEqual(writes, ['object', 'ref']);
    await run();
    assert.equal(writes.at(-1), 'publish');
});

test('a retry cannot adopt the stable ref from a separate dispatch with another valid report', async t => {
    const { select, run, context, git, qualification, writes } = await rehearsal(t);
    await select();
    const create = git.createTag;
    git.createTag = async params => {
        await create(params);
        throw new Error('lost object response');
    };
    await assert.rejects(run(), /lost object response/);
    git.createTag = create;
    const other = structuredClone(qualification);
    other.results[0].gates.mining.evidence = 'valid replacement evidence';
    const input = JSON.stringify(other);
    await select();
    assert.equal(context.runId, 2);
    const createRef = git.createRef;
    git.createRef = async params => {
        await createRef(params);
        throw new Error('lost ref response');
    };
    await assert.rejects(run(input), /lost ref response/);
    context.runId = 1;
    process.env.GITHUB_RUN_ATTEMPT = '2';
    await assert.rejects(run(input), /approval record/);
    assert.deepEqual(writes, ['object', 'object', 'ref']);
    context.runId = 2;
    await run(input);
    assert.equal(writes.at(-1), 'publish');
});

test('stops uploading if the original draft is published or retargeted mid-upload', async t => {
    for (const change of [{ draft: false }, { tag_name: 'v3.0.1' }, { body: 'other release' }]) {
        const { select, run, repos, releases, assets, writes } = await rehearsal(t);
        await select();
        const upload = repos.uploadReleaseAsset;
        repos.uploadReleaseAsset = async params => {
            await upload(params);
            releases[0] = { ...releases[0], ...change };
        };
        await assert.rejects(run(), /draft|release/i);
        assert.equal(assets.length, 1);
        assert.deepEqual(writes, ['object', 'ref', 'draft', 'upload ' + file]);
    }
});

for (const starter of [false, true]) {
    const operation = starter ? 'deleting a starter' : 'uploading the JAR';
    test(`rechecks the draft inventory after a producer audit before ${operation}`, async t => {
        const { select, run, github, actions, repos, releases, assets, writes } = await rehearsal(t);
        await select();
        const empty = { id: 41, name: file, state: 'starter', size: 0 };
        if (starter) assets.push(empty);
        repos.getRelease = async () => ({ data: { ...releases[0], assets: structuredClone(assets) } });
        repos.getReleaseAsset = async () => ({ data: empty });
        repos.deleteReleaseAsset = async ({ asset_id }) => {
            assert.equal(asset_id, empty.id);
            writes.push('delete starter');
            assets.shift();
        };
        let inspected = false;
        const paginate = github.paginate;
        github.paginate = async (method, params) => {
            if (method === repos.listReleaseAssets) inspected = true;
            return structuredClone(await paginate(method, params));
        };
        const list = actions.listWorkflowRunArtifacts;
        actions.listWorkflowRunArtifacts = async params => {
            if (inspected && params.run_id === identity.runId) {
                actions.listWorkflowRunArtifacts = list;
                assets.push({ name: 'conflict.txt', state: 'uploaded', size: 1 });
            }
            return list(params);
        };
        await assert.rejects(run(), /Unexpected draft release asset/);
        assert.deepEqual(writes, ['object', 'ref', 'draft']);
        assert.equal(releases[0].draft, true);
        assets.pop();
        process.env.GITHUB_RUN_ATTEMPT = '2';
        await run();
        assert.equal(writes.includes('delete starter'), starter);
        assert.equal(writes.at(-1), 'publish');
    });
}

for (const published of [false, true]) {
    const state = published ? 'published release' : 'draft';
    test(`rejects a ${state} if the JAR disappears during the final producer audit`, async t => {
        const { select, run, github, actions, repos, releases, assets, writes } = await rehearsal(t);
        await select();
        if (published) {
            await run();
            process.env.GITHUB_RUN_ATTEMPT = '2';
        }
        const previous = [...writes];
        // An existing release has a complete list at preflight as well as after the upload loop.
        let complete = 0;
        const paginate = github.paginate;
        github.paginate = async (method, params) => {
            const rows = await paginate(method, params);
            if (method === repos.listReleaseAssets && rows.length === 3) complete++;
            return structuredClone(rows);
        };
        const list = actions.listWorkflowRunArtifacts;
        actions.listWorkflowRunArtifacts = async params => {
            if (complete === (published ? 2 : 1) && params.run_id === identity.runId && assets.length === 3) {
                assert.equal(assets.shift().name, file);
            }
            return list(params);
        };
        repos.getRelease = async () => ({ data: { ...releases[0], assets: structuredClone(assets) } });
        await assert.rejects(run(), /missing/);
        assert.equal(assets.length, 2);
        assert.equal(releases[0].draft, !published);
        if (published) assert.deepEqual(writes, previous);
        else assert.equal(writes.includes('publish'), false);
    });
}

test('rejects lost or conflicting publication responses even if subsequent reads would match', async t => {
    for (const change of [
        () => { throw new Error('lost publication response'); }, data => { delete data.assets; },
        data => { data.id++; }, data => { data.tag_name = 'v3.0.1'; }, data => { data.name = 'other'; },
        data => { data.prerelease = true; }, data => { data.draft = true; }, data => { data.body = line; },
        data => { data.assets.shift(); }, data => { data.assets.push({ name: 'other' }); },
        data => { data.assets[0].digest = 'sha256:' + '0'.repeat(64); },
    ]) {
        const { select, run, repos, releases, writes } = await rehearsal(t);
        await select();
        const publish = repos.updateRelease;
        repos.updateRelease = async params => {
            const response = await publish(params);
            change(response.data);
            return response;
        };
        await assert.rejects(run(), /reconcile.*manually/i);
        assert.equal(releases[0].draft, false);
        assert.equal(writes.at(-1), 'publish');
        const previous = [...writes];
        process.env.GITHUB_RUN_ATTEMPT = '2';
        await run();
        assert.deepEqual(writes, previous);
    }
});

test('stops after publication when fresh release data, assets or refs disagree and never repairs a conflict', async t => {
    for (const change of [
        state => { state.assets.shift(); },
        state => { state.assets.push({ name: 'other', size: 1, state: 'uploaded' }); },
        state => { state.assets[0].size++; },
        state => { state.assets[0].digest = 'sha256:' + '0'.repeat(64); },
        state => { state.releases[0].body = line; },
        state => { state.refs.get('tags/' + state.tag).sha = state.source.tagObject; },
        state => { state.branch.commit.sha = commit; },
    ]) {
        const state = await rehearsal(t);
        const { select, run, repos, releases, writes } = state;
        await select();
        const publish = repos.updateRelease;
        repos.updateRelease = async params => {
            const response = await publish(params);
            change(state);
            return response;
        };
        await assert.rejects(run(), /reconcile.*manually/i);
        assert.equal(releases[0].draft, false);
        assert.equal(writes.at(-1), 'publish');
        const previous = [...writes];
        process.env.GITHUB_RUN_ATTEMPT = '2';
        await assert.rejects(run());
        assert.deepEqual(writes, previous);
    }
});

test('recovers lost object, ref, draft and upload responses, verifies the original bytes and repeats without writes', async t => {
    const state = await rehearsal(t, { original: process.env.REHEARSE_DIRECTORY });
    const { select, run, git, repos, producer, refs, objects, qualification, source, tag, releases, assets, writes } = state;
    await select();
    for (const [client, method] of [[git, 'createTag'], [git, 'createRef'], [repos, 'createRelease'], [repos, 'uploadReleaseAsset']]) {
        const operation = client[method];
        client[method] = async params => {
            await operation(params);
            throw new Error('simulated interruption');
        };
        await assert.rejects(run(), /simulated interruption/);
        client[method] = operation;
        if (method === 'createTag') {
            process.env.GITHUB_RUN_ATTEMPT = '2';
            await assert.rejects(run(), /new dispatch/);
            process.env.GITHUB_RUN_ATTEMPT = '1';
            await select();
        } else {
            process.env.GITHUB_RUN_ATTEMPT = String(Number(process.env.GITHUB_RUN_ATTEMPT) + 1);
        }
    }
    assert.deepEqual(writes, ['object', 'object', 'ref', 'draft', 'upload ' + file]);
    const object = objects.get(refs.get('tags/' + tag).sha);
    const message = `ShareControl ${qualification.version}\n\n${line}\nQualification-SHA256: ${hash(JSON.stringify(qualification))}\n`;
    assert.equal(object.message, message);
    assert.equal(object.tag, tag);
    assert.deepEqual(object.object, { type: 'commit', sha: source.commit });
    for (const invalid of ['', 'Configuration: current 2, supported 1', line, message + line, message + 'extra']) {
        object.message = invalid;
        await assert.rejects(run(), /Configuration|does not bind/);
    }
    object.message = message;
    const stale = structuredClone(qualification);
    stale.results[0].gates.mining.evidence += '/different';
    await assert.rejects(run(JSON.stringify(stale)), /does not bind/);
    const draftBody = releases[0].body;
    const upload = repos.uploadReleaseAsset;
    repos.uploadReleaseAsset = async params => {
        await upload(params);
        producer.run_attempt = 2;
    };
    await assert.rejects(run(), /workflow run/);
    assert.equal(assets.length, 2);
    assert.equal(releases[0].draft, true);
    producer.run_attempt = 1;
    repos.uploadReleaseAsset = upload;
    await run();
    const published = [...writes];
    await run();
    process.env.GITHUB_RUN_ATTEMPT = '1';
    await select();
    await run();
    assert.deepEqual(writes, published);
    assert.equal(releases.length, 1);
    assert.equal(assets.length, 3);
    assert.equal(assets[0].digest, 'sha256:' + source.artifacts.find(row => row.name === file).sha256);
    assert.equal(releases[0].draft, false);
    assert.equal(releases[0].body, draftBody);
    assert.ok(draftBody.includes('/actions/runs/' + source.runId));
    assert.equal(draftBody.split('\n').filter(text => text === line).length, 1);
    assert.match(draftBody, /<!-- sharecontrol-release-schema: 1 -->/);
    assert.match(draftBody, /Generated notes/);
    if (process.env.REHEARSE_DIRECTORY) console.log(tag, source.commit, source.runId, assets[0].digest, hash(JSON.stringify(qualification)));
    releases[0].body += '\n' + line;
    await assert.rejects(run(), /Configuration/);
    releases[0].body = draftBody;
    assets.pop();
    await assert.rejects(run(), /Incomplete published release/);
    assert.deepEqual(writes, published);
});

test('routes only fresh direct annotated pushes and refuses a second candidate attempt', async t => {
    const saved = { ...process.env };
    const env = {
        TAG: identity.tag, TAG_OBJECT: identity.tagObject, TESTED_COMMIT: commit,
        RELEASE_VERSION: version, GITHUB_RUN_ATTEMPT: '1',
    };
    Object.assign(process.env, env);
    t.after(() => {
        for (const key of Object.keys(env)) {
            if (saved[key] === undefined) delete process.env[key];
            else process.env[key] = saved[key];
        }
    });
    let sha = identity.tagObject;
    const github = { rest: {
        git: {
            getRef: async ({ ref }) => ({ data: { ref: 'refs/' + ref, object: { type: 'tag', sha } } }),
            getTag: async () => ({ data: {
                tag: process.env.TAG, sha, message: line, object: { type: 'commit', sha: commit },
            } }),
        },
        actions: { getWorkflow: async () => ({ data: { id: identity.workflowId } }) },
    } };
    const route = async change => {
        const output = {};
        await prepareTag(github, {
            payload: { created: true, deleted: false, forced: false, after: commit, ...change },
            repo: { owner: 'h1karo', repo: 'sharecontrol' }, ref: 'refs/tags/' + process.env.TAG, sha: commit, runId: identity.runId,
        }, { info() {}, setOutput: (key, value) => { output[key] = value; } });
        return output;
    };
    const candidate = await route();
    assert.equal(candidate.route, 'candidate');
    assert.deepEqual(JSON.parse(candidate.source), identity);
    for (const change of [{ created: false }, { deleted: true }, { forced: true }, { after: 'other' }]) {
        await assert.rejects(route(change), /new tag push/);
    }
    assert.equal((await route({ after: identity.tagObject })).route, 'candidate');
    await assert.rejects(route({ after: 'b'.repeat(40) }), /new tag push/);
    sha = 'e'.repeat(40);
    await assert.rejects(route(), /tag changed/);
    sha = identity.tagObject;
    process.env.GITHUB_RUN_ATTEMPT = '2';
    await assert.rejects(route(), /identity/);
    process.env.TAG = 'v3.0.0';
    process.env.GITHUB_RUN_ATTEMPT = '1';
    assert.deepEqual(await route(), {});
});

test('reads the JVM reported by the running Paper process', () => {
    const boot = '[05:18:08 INFO]: [bootstrap] Running Java 25 (OpenJDK 64-Bit Server VM 25.0.5.1+2-LTS; Eclipse Adoptium)';
    assert.equal(paperRuntime(boot), environment.javaRuntime);
    assert.notEqual(paperRuntime(boot.replace('+2-', '+3-')), environment.javaRuntime);
    assert.equal(paperRuntime('java.runtime.version = ' + environment.javaRuntime), undefined);
});

test('requires the floor and latest exactly once on the observed JVM', async () => {
    const floor = { ...paperFloor, latest: false };
    const latest = { ...floor, id: 278, sha256: 'a'.repeat(64), latest: true };
    const adapter = { id: 'paper', jar: file, java: 25, versions: ['26.3'] };
    const observed = [environment, { ...environment, platform: { type: 'paper', version: '278' } }];
    const check = (servers, testedEnvironments = observed) =>
        verifiedArtifact(version, adapter, { ...evidence, servers, testedEnvironments }, jar);
    assert.deepEqual(releaseBuilds(paperFloor), [paperFloor]);
    assert.deepEqual(releaseBuilds(latest), [paperFloor, latest]);
    assert.deepEqual(check([floor, latest]).testedEnvironments, observed);
    for (const pins of [undefined, [floor], [latest], [floor, floor], [latest, latest],
        [{ ...floor, sha256: latest.sha256 }, latest], [floor, { ...latest, id: 277 }]]) {
        assert.throws(() => check(pins));
    }
    assert.throws(() => check([latest], [observed[1]]));
    assert.throws(() => check([floor, latest], [environment, environment]));
    assert.throws(() => check([floor, latest], [environment, { ...observed[1], javaRuntime: '25' }]));
    await assert.rejects(getFloorJar('unused', async () => Response.json({
        id: 273, channel: 'STABLE', downloads: { 'server:default': {
            checksums: { sha256: latest.sha256 }, url: 'https://fill-data.papermc.io/wrong.jar',
        } },
    })), /floor metadata/);
});
