import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { test } from 'node:test';
import { candidateVersion, prepareTag } from './candidate.mjs';
import { commit, identity, line, version } from './fixtures/candidate.mjs';
import { dispatcher, rehearsal } from './fixtures/promotion.mjs';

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
