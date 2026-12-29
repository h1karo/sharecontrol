import { createHash } from 'node:crypto';
import { writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { isDeepStrictEqual } from 'node:util';
import { readAdapters } from '../../../scripts/release/adapters.mjs';
import { candidateVersion, qualificationLine, readSource, verifyDownloads, workflow } from './candidate.mjs';
import { prepareDownloadedArtifacts } from './downloads.mjs';
import { githubRepository, publishPreparedRelease } from './publish.mjs';
import { configuration, parseQualification, verifyAnnotation, verifyQualification } from './qualification.mjs';

const repository = 'h1karo/sharecontrol';
const recordName = 'promotion-object.txt';

function dispatch(context) {
    const { inputs } = context.payload;
    if (context.eventName !== 'workflow_dispatch' || context.ref !== 'refs/heads/release' ||
        context.payload.repository?.full_name !== repository || `${context.repo.owner}/${context.repo.repo}` !== repository ||
        !/^[a-f0-9]{40}$/u.test(context.sha) || !isDeepStrictEqual(Object.keys(inputs ?? {}), ['candidate'])) {
        throw new Error('Expected a manual promotion on the release branch of the original repository');
    }
    const version = candidateVersion(inputs.candidate);
    return { candidate: inputs.candidate, version, tag: `v${version}` };
}

async function currentCandidate(github, context) {
    const { repo } = context;
    const { candidate } = dispatch(context);
    const { actions, repos } = github.rest;
    const { data: project } = await repos.get(repo);
    const { data: branch } = await repos.getBranch({ ...repo, branch: 'release' });
    if (project.full_name !== repository || project.default_branch !== 'release' || branch.name !== 'release' ||
        branch.protected !== true || branch.commit.sha !== context.sha) {
        throw new Error('Dispatch is no longer at the protected default branch tip');
    }
    const annotation = await verifyAnnotation(github, repo, candidate);
    if (!/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ$/u.test(annotation.taggedAt) ||
        !Number.isFinite(Date.parse(annotation.taggedAt))) {
        throw new Error('Missing UTC tagger date on the candidate');
    }
    const { data: runs } = await actions.listWorkflowRuns({
        ...repo, workflow_id: 'release.yml', event: 'push', branch: candidate, per_page: 100,
    });
    if (runs.total_count !== 1 || runs.workflow_runs.length !== 1 || runs.workflow_runs[0].head_branch !== candidate) {
        throw new Error('Expected one unambiguous Release push for this candidate');
    }
    const [run] = runs.workflow_runs;
    const source = await readSource(github, context, {
        repository, workflow, workflowId: run.workflow_id, tag: candidate, tagObject: annotation.sha,
        commit: annotation.commit, runId: run.id, attempt: 1,
    }, true, context.sha);
    return { source, candidateTaggedAt: annotation.taggedAt };
}

// GITHUB_TOKEN cannot authorize new or modified workflow files on an older target.
async function checkWorkflows(github, context, commit) {
    const filesAt = async ref => {
        const { data } = await github.rest.repos.getContent({ ...context.repo, path: '.github/workflows', ref });
        if (!Array.isArray(data) || data.length >= 1000 || data.some(entry => entry.type !== 'file')) {
            throw new Error('Cannot compare the candidate workflow files');
        }
        return new Map(data.map(entry => [entry.path, entry.sha]));
    };
    const previous = await filesAt(commit);
    const current = await filesAt(context.sha);
    if (!previous.has(workflow) || !current.has('.github/workflows/promote-rc.yml') ||
        [...previous].some(([path, sha]) => !sha || current.get(path) !== sha)) {
        throw new Error('Candidate adds or modifies workflows relative to release');
    }
}

async function stableAnnotation(github, repo, tag, commit) {
    let ref;
    try {
        ref = (await github.rest.git.getRef({ ...repo, ref: `tags/${tag}` })).data;
    } catch (error) {
        if (error.status === 404) return null;
        throw error;
    }
    return verifyAnnotation(github, repo, tag, commit, ref);
}

export async function selectCandidate(github, context) {
    if (process.env.GITHUB_RUN_ATTEMPT !== '1') throw new Error('Retry only the failed publication job');
    const { source, candidateTaggedAt } = await currentCandidate(github, context);
    await checkWorkflows(github, context, source.commit);
    const stable = await stableAnnotation(github, context.repo, dispatch(context).tag, source.commit);
    return { dispatcher: context.sha, source, stableObject: stable?.sha ?? null, candidateTaggedAt };
}

async function recheck(github, context, selection) {
    const { source, candidateTaggedAt } = await currentCandidate(github, context);
    if (selection.dispatcher !== context.sha || selection.candidateTaggedAt !== candidateTaggedAt ||
        !isDeepStrictEqual(selection.source, source)) {
        throw new Error('Selected candidate or artifact inventory changed');
    }
}

async function checkFiles(directory, source, version) {
    await verifyDownloads(directory, source, source.commit, version);
    const { assets, artifacts, missing } = await prepareDownloadedArtifacts(await readAdapters(), directory, version, { requireManifest: true });
    for (const [name, bytes] of missing) {
        await writeFile(join(directory, name), bytes, { flag: 'wx' });
    }
    return { assets, artifacts };
}

export async function summarize(github, context, core, selection, directory = 'verified') {
    const { candidate, tag, version } = dispatch(context);
    const { source } = selection;
    await recheck(github, context, selection);
    await checkFiles(directory, source, version);
    const stable = await stableAnnotation(github, context.repo, tag, source.commit);
    if ((stable?.sha ?? null) !== selection.stableObject) throw new Error('Stable ref changed before review');
    const url = `${context.serverUrl}/${repository}/actions/runs/${source.runId}`;
    await core.summary.addHeading(`Promote ${candidate} to ${tag}`)
        .addLink(`Original Release run ${source.runId}, attempt 1`, url)
        .addCodeBlock(JSON.stringify(selection, null, 2), 'json')
        .addRaw('Compare the full inventory and expiry with the reviewed qualification before approving.')
        .write();
}

function acceptedReport(input, selection, version) {
    if (!input) throw new Error('Missing gameplay qualification report');
    const bytes = Buffer.from(input, 'base64');
    if (input !== bytes.toString('base64')) throw new Error('Invalid qualification encoding');
    if (bytes.length >= 36 * 1024) throw new Error('Encoded qualification must fit the environment secret');
    const text = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes);
    const report = parseQualification(text);
    if (report?.version !== version || report.commit !== selection.source.commit ||
        !isDeepStrictEqual(report.source, selection.source)) {
        throw new Error('Qualification does not match the selected candidate');
    }
    return { text, message: `ShareControl ${version}\n\n${configuration}\n${qualificationLine(report)}\n` };
}

// The RC timestamp is immutable across attempts and dispatches, including a lost createRef response.
function stableTag(selection, tag, message) {
    const tagger = {
        name: 'github-actions[bot]', email: '41898282+github-actions[bot]@users.noreply.github.com',
        date: selection.candidateTaggedAt,
    };
    const object = selection.source.commit;
    const seconds = Date.parse(tagger.date) / 1000;
    const body = `object ${object}\ntype commit\ntag ${tag}\n` +
        `tagger ${tagger.name} <${tagger.email}> ${seconds} +0000\n\n${message}`;
    const sha = createHash('sha1').update(`tag ${Buffer.byteLength(body)}\0${body}`).digest('hex');
    return { sha, request: { tag, message, object, type: 'commit', tagger } };
}

async function checkTarget(github, context, selection, message, expectedObject, resume = false) {
    const { tag } = dispatch(context);
    const stable = await stableAnnotation(github, context.repo, tag, selection.source.commit);
    // A retry can only resume an established ref. Creating a missing one requires a new approval.
    if (!stable && process.env.GITHUB_RUN_ATTEMPT !== '1') {
        throw new Error('No stable ref to resume. Review the qualification and start a new dispatch');
    }
    const retry = resume && Number(process.env.GITHUB_RUN_ATTEMPT) > 1 && expectedObject === null;
    if ((!retry && expectedObject !== (stable?.sha ?? null)) ||
        (stable && (stable.message !== message || stable.sha !== stableTag(selection, tag, message).sha))) {
        throw new Error('Stable annotation does not bind this qualification or tag object changed');
    }
    return stable;
}

export async function authorize(github, context, selection) {
    const { version } = dispatch(context);
    const accepted = acceptedReport(process.env.SHARECONTROL_QUALIFICATION_B64, selection, version);
    await recheck(github, context, selection);
    await checkTarget(github, context, selection, accepted.message, selection.stableObject, true);
    return selection.source;
}

async function verifiedPromotion(github, context, selection, directory) {
    const { version, tag } = dispatch(context);
    const { source } = selection;
    const { commit } = source;
    const { text, message } = acceptedReport(process.env.SHARECONTROL_QUALIFICATION_B64, selection, version);
    const { assets: expected, artifacts } = await checkFiles(directory, source, version);
    verifyQualification(text, commit, version, artifacts);
    await recheck(github, context, selection);
    const existing = await checkTarget(github, context, selection, message, selection.stableObject, true);
    const target = stableTag(selection, tag, message);
    // Keep the historical parsed qualification digest in Git. For retries also bind the exact UTF-8 bytes.
    const receipt = createHash('sha256')
        .update(`${context.runId}\n${context.sha}\n${target.sha}\n`).update(text).digest('hex') + '\n';
    return { tag, message, expected, existing, target, receipt };
}

// Only the first attempt can record this approval, outside the verified downloads.
export async function recordApproval(github, context, selection, directory = 'verified', temp = process.env.RUNNER_TEMP) {
    if (process.env.GITHUB_RUN_ATTEMPT !== '1') throw new Error('Cannot replace the approval record');
    const { receipt } = await verifiedPromotion(github, context, selection, directory);
    await writeFile(join(temp, recordName), receipt, { flag: 'wx' });
}

async function verifyRecord(github, context, receipt, id) {
    const { data } = await github.rest.actions.listWorkflowRunArtifacts({
        ...context.repo, run_id: context.runId, per_page: 100,
    });
    const [file] = data.artifacts;
    const digest = createHash('sha256').update(receipt).digest('hex');
    if (data.total_count !== 1 || data.artifacts.length !== 1 || file.name !== recordName ||
        !Number.isSafeInteger(file.id) || file.id < 1 || (id !== undefined && id !== file.id) ||
        file.workflow_run?.id !== context.runId || file.workflow_run.head_sha !== context.sha ||
        file.expired !== false || !(Date.parse(file.expires_at) > Date.now()) ||
        file.size_in_bytes !== Buffer.byteLength(receipt) || file.digest !== 'sha256:' + digest) {
        throw new Error('Missing or conflicting approval record for this dispatch');
    }
    return file.id;
}

async function verifyLiveRefs(github, context, source) {
    const { data: candidate } = await github.rest.git.getRef({ ...context.repo, ref: 'tags/' + source.tag });
    if (candidate.object.type !== 'tag' || candidate.object.sha !== source.tagObject) throw new Error('Candidate tag moved');
    const { data: branch } = await github.rest.git.getRef({ ...context.repo, ref: 'heads/release' });
    if (branch.object.type !== 'commit' || branch.object.sha !== context.sha) throw new Error('Stale release branch');
}

export async function promote(github, context, selection, directory = 'verified') {
    const { repo } = context;
    const { source } = selection;
    const { commit } = source;
    const { tag, message, expected, existing, target, receipt } = await verifiedPromotion(github, context, selection, directory);
    const uploaded = process.env.GITHUB_RUN_ATTEMPT === '1' ? Number(process.env.APPROVAL_ARTIFACT_ID) : undefined;
    const record = await verifyRecord(github, context, receipt, uploaded);

    const git = github.rest.git;
    let object = existing?.sha ?? null;
    const publisher = githubRepository(github, context, directory, {
        source,
        async verifySource() {
            await verifyRecord(github, context, receipt, record);
            await recheck(github, context, selection);
        },
        async verifyRefs() {
            await checkTarget(github, context, selection, message, object);
            await verifyLiveRefs(github, context, source);
        },
    });
    if (!existing) {
        await publisher.requireUnusedName(tag);
        const { sha, request } = target;
        const { data } = await git.createTag({ ...repo, ...request });
        if (data.sha !== sha || data.tag !== tag || data.message !== message ||
            data.object.type !== 'commit' || data.object.sha !== commit) {
            throw new Error('Unexpected stable tag object');
        }
        await publisher.requireUnusedName(tag);
        // Never patch a colliding ref. A lost response is reconciled on the next approved attempt.
        await git.createRef({ ...repo, ref: `refs/tags/${tag}`, sha: data.sha });
        object = data.sha;
    }
    await publisher.verifyTag();
    await publishPreparedRelease(publisher, tag, commit, expected);
    return object;
}
