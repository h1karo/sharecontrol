import { isDeepStrictEqual } from 'node:util';

export const configuration = 'Configuration: current 1, supported 1';
export const gates = [
    'installation', 'mining', 'structures', 'profiles', 'recovery', 'transfers',
    'production', 'locales', 'updates', 'lifecycle', 'performance',
];

export function verifyConfiguration(message) {
    const lines = message?.split(/\r?\n/u).filter(line => /^\s*configuration\s*:/iu.test(line));
    if (lines?.length !== 1 || lines[0] !== configuration) {
        throw new Error(`Expected exactly one line: ${configuration}`);
    }
}

export async function verifyAnnotation(client, repo, tag, commit, ref) {
    ref ??= (await client.rest.git.getRef({ ...repo, ref: `tags/${tag}` })).data;
    if (ref.ref !== `refs/tags/${tag}` || ref.object.type !== 'tag' || !/^[a-f0-9]{40}$/u.test(ref.object.sha)) {
        throw new Error('Expected an annotated release tag');
    }
    const { data } = await client.rest.git.getTag({ ...repo, tag_sha: ref.object.sha });
    if (data.sha !== ref.object.sha || data.tag !== tag || data.object.type !== 'commit' ||
        !/^[a-f0-9]{40}$/u.test(data.object.sha) || (commit !== undefined && data.object.sha !== commit)) {
        throw new Error('Annotation does not identify the tested commit');
    }
    verifyConfiguration(data.message);
    return { sha: ref.object.sha, message: data.message, commit: data.object.sha, taggedAt: data.tagger?.date };
}

export function parseQualification(input) {
    if (!input) throw new Error('Missing gameplay qualification report');
    if (Buffer.byteLength(input) >= 48 * 1024) throw new Error('Qualification exceeds 48 KiB');
    try {
        return JSON.parse(input);
    } catch {
        // A SyntaxError can include a private excerpt of the report.
        throw new Error('Invalid qualification JSON');
    }
}

// Compare with normalized evidence from the verified downloads, never with a second build.
export function verifyQualification(input, commit, version, artifacts) {
    const report = parseQualification(input);
    if (!/^[0-9a-f]{40}$/u.test(commit) || report?.commit !== commit || report.version !== version ||
        !Array.isArray(report.results) || report.results.length !== artifacts.length) {
        throw new Error('Qualification must cover this commit, version and every artifact');
    }
    for (const { file, sha256, testedEnvironments } of artifacts) {
        const result = report.results.find(row => row?.file === file);
        if (!result || result.sha256 !== sha256 ||
            !isDeepStrictEqual(result.testedEnvironments, testedEnvironments)) {
            throw new Error(`Qualification does not match verified bytes and environments for ${file}`);
        }
        if (!isDeepStrictEqual(result.failures, []) || !Array.isArray(result.exclusions) ||
            !result.exclusions.every(reason => typeof reason === 'string' && reason.trim())) {
            throw new Error(`Expected no failures and an explicit list of exclusions for ${file}`);
        }
        if (Object.keys(result.gates ?? {}).some(name => !gates.includes(name))) {
            throw new Error(`Unexpected qualification gate for ${file}`);
        }
        for (const gate of gates) {
            const check = result.gates?.[gate];
            if (check?.status !== 'pass' || typeof check.evidence !== 'string' || !check.evidence.trim()) {
                throw new Error(`Missing passing evidence for ${file}: ${gate}`);
            }
        }
    }
}
