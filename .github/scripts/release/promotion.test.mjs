import assert from 'node:assert/strict';
import { readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { test } from 'node:test';
import { verifyDownloads } from './candidate.mjs';
import { recordApproval } from './promotion.mjs';
import { commit, file, identity, line, version } from './fixtures/candidate.mjs';
import { dispatcher, hash, rehearsal, secret } from './fixtures/promotion.mjs';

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
    await assert.rejects(run(Buffer.from([0xff])), { code: 'ERR_ENCODING_INVALID_ENCODED_DATA' });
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
    const { select, run, git, qualification, writes, records, context, refs, tag } = await rehearsal(t);
    await select();
    const create = git.createRef;
    git.createRef = async params => {
        await create(params);
        throw new Error('lost ref response');
    };
    await assert.rejects(run(), /lost ref response/);
    const object = refs.get('tags/' + tag).sha;
    const receipt = hash([context.runId, context.sha, object, JSON.stringify(qualification)].join('\n')) + '\n';
    assert.equal(records.get(context.runId)[0].digest, 'sha256:' + hash(receipt));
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
