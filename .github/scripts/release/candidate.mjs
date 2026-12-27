import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { join } from 'node:path';
import { isDeepStrictEqual } from 'node:util';
import { readAdapters } from '../../../scripts/release/adapters.mjs';
import { verifyAnnotation } from './qualification.mjs';

const workflow = '.github/workflows/release.yml';
const positive = value => Number.isSafeInteger(value) && value > 0;
const digest = bytes => createHash('sha256').update(bytes).digest('hex');

export function qualificationLine(report) {
    return `Qualification-SHA256: ${digest(JSON.stringify(report))}`;
}

function checkIdentity(source, commit, version) {
    if (source?.workflow !== workflow || !positive(source.workflowId) || !positive(source.runId) ||
        source.attempt !== 1 || source.commit !== commit || !/^[a-f0-9]{40}$/u.test(source.tagObject) ||
        !/^v(?:[3-9]|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)-rc\.[1-9]\d*$/u.test(source.tag) ||
        source.tag.split('-')[0] !== `v${version}`) {
        throw new Error('Invalid candidate identity');
    }
}

async function checkInventory(artifacts) {
    const expected = (await readAdapters()).flatMap(({ jar }) => [jar, jar + '.evidence.json', jar + '.manifest.json']).sort();
    if (!isDeepStrictEqual(artifacts.map(file => file.name), expected) ||
        new Set(artifacts.map(file => file.id)).size !== expected.length ||
        artifacts.some(file => !positive(file.id) || !positive(file.size) || !/^[a-f0-9]{64}$/u.test(file.sha256) ||
            !(Date.parse(file.expiresAt) > Date.now()))) {
        throw new Error('Incomplete, ambiguous or expired candidate artifacts');
    }
}

export async function verifyDownloads(directory, source, commit, version) {
    checkIdentity(source, commit, version);
    const { artifacts, ...identity } = source;
    await checkInventory(artifacts);
    for (const { name, size, sha256 } of artifacts) {
        const bytes = await readFile(join(directory, name));
        if (bytes.length !== size || digest(bytes) !== sha256) throw new Error(`Candidate bytes changed: ${name}`);
        if (name.endsWith('.evidence.json') && !isDeepStrictEqual(JSON.parse(bytes).source, identity)) {
            throw new Error('Server evidence is from another candidate');
        }
    }
}

export async function readSource(github, context, identity, completed) {
    const { repo } = context;
    const actions = github.rest.actions;
    const { data: producer } = await actions.getWorkflow({ ...repo, workflow_id: 'release.yml' });
    const { data: run } = await actions.getWorkflowRun({ ...repo, run_id: identity.runId });
    const repository = `${repo.owner}/${repo.repo}`;
    if (identity.repository !== repository || run.repository.full_name !== repository ||
        run.head_repository?.full_name !== repository || run.event !== 'push' || run.head_branch !== identity.tag ||
        run.head_sha !== identity.commit || run.id !== identity.runId || run.run_attempt !== identity.attempt ||
        producer.path !== workflow || producer.id !== identity.workflowId || run.workflow_id !== producer.id ||
        run.path !== workflow || (completed && (run.status !== 'completed' || run.conclusion !== 'success'))) {
        throw new Error('Unexpected candidate workflow run');
    }
    const candidate = await verifyAnnotation(github, repo, identity.tag, identity.commit);
    if (candidate.sha !== identity.tagObject) throw new Error('Candidate tag moved');
    const { data: branch } = await github.rest.git.getRef({ ...repo, ref: 'heads/release' });
    if (branch.object.type !== 'commit') throw new Error('Expected the release branch');
    const { data: history } = await github.rest.repos.compareCommitsWithBasehead({
        ...repo, basehead: `${identity.commit}...${branch.object.sha}`, per_page: 1,
    });
    if (history.merge_base_commit.sha !== identity.commit) throw new Error('Candidate outside release history');

    const { data } = await actions.listWorkflowRunArtifacts({ ...repo, run_id: identity.runId, per_page: 100 });
    if (data.total_count !== data.artifacts.length || data.artifacts.some(file => file.expired !== false)) {
        throw new Error('Incomplete or expired candidate inventory');
    }
    const artifacts = data.artifacts.map(file => ({
        name: file.name, id: file.id, size: file.size_in_bytes, expiresAt: file.expires_at,
        sha256: file.digest?.startsWith('sha256:') ? file.digest.slice(7) : undefined,
    })).sort((a, b) => a.name < b.name ? -1 : a.name === b.name ? 0 : 1);
    await checkInventory(artifacts);
    return { ...identity, artifacts };
}

export async function prepareTag(github, context, core) {
    const { TAG, TAG_OBJECT, TESTED_COMMIT, RELEASE_VERSION } = process.env;
    const { payload, repo } = context;
    if (payload.created !== true || payload.deleted !== false || payload.forced !== false ||
        context.ref !== `refs/tags/${TAG}` || context.sha !== TESTED_COMMIT ||
        ![TAG_OBJECT, TESTED_COMMIT].includes(payload.after)) throw new Error('Expected a new tag push');
    const annotation = await verifyAnnotation(github, repo, TAG, TESTED_COMMIT);
    if (annotation.sha !== TAG_OBJECT) throw new Error('Pushed tag changed');
    // A peeled event identifies only the commit. The maintainer compares this object with the pre-push record.
    core.info(`Validated tag object: ${TAG_OBJECT}`);
    if (TAG === `v${RELEASE_VERSION}`) {
        core.setOutput('route', 'stable');
        return;
    }
    const { data } = await github.rest.actions.getWorkflow({ ...repo, workflow_id: 'release.yml' });
    const identity = {
        repository: `${repo.owner}/${repo.repo}`, workflow, workflowId: data.id,
        tag: TAG, tagObject: TAG_OBJECT, commit: TESTED_COMMIT,
        runId: context.runId, attempt: Number(process.env.GITHUB_RUN_ATTEMPT),
    };
    checkIdentity(identity, TESTED_COMMIT, RELEASE_VERSION);
    core.setOutput('source', JSON.stringify(identity));
    core.setOutput('route', 'candidate');
}

export async function verifyPromotion(github, context) {
    const { TAG, TAG_OBJECT, TESTED_COMMIT, RELEASE_VERSION, SHARECONTROL_QUALIFICATION } = process.env;
    if (!SHARECONTROL_QUALIFICATION) throw new Error('Missing gameplay qualification report');
    const report = JSON.parse(SHARECONTROL_QUALIFICATION);
    if (TAG !== `v${RELEASE_VERSION}` || report.commit !== TESTED_COMMIT || report.version !== RELEASE_VERSION) {
        throw new Error('Stable tag and qualification disagree');
    }
    checkIdentity(report.source, TESTED_COMMIT, RELEASE_VERSION);
    const { artifacts, ...identity } = report.source;
    const current = await readSource(github, context, identity, true);
    if (!isDeepStrictEqual(artifacts, current.artifacts)) throw new Error('Candidate inventory changed');
    const annotation = await verifyAnnotation(github, context.repo, TAG, TESTED_COMMIT);
    const lines = annotation.message.split(/\r?\n/u).filter(line => /^\s*qualification-sha256\s*:/iu.test(line));
    if (annotation.sha !== TAG_OBJECT || lines.length !== 1 || lines[0] !== qualificationLine(report)) {
        throw new Error('Stable annotation does not bind this qualification');
    }
    return current;
}
