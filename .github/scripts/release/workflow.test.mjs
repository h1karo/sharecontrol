import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { test } from 'node:test';
import { Script } from 'node:vm';
import { load } from 'js-yaml';

const report = '${{ secrets.SHARECONTROL_QUALIFICATION_B64 }}';
const selection = '${{ steps.source.outputs.selection }}';
const firstAttempt = "github.run_attempt == '1'";

// Only trim delimiters of simple context references. Preserve literal text and path suffixes.
function binding(value) {
    if (typeof value !== 'string') return value;
    return value.replace(/^\$\{\{\s*([\w.-]+)\s*\}\}/u, '${{ $1 }}');
}

function actionInputs(step) {
    return Object.fromEntries(Object.entries(step.with).map(([key, value]) => [key, binding(value)]));
}

function condition(value) {
    // Fold spacing around comparison and conjunction operators outside quoted operands.
    const expression = value?.trim().replace(/^\$\{\{(.*)\}\}$/su, '$1').trim();
    return expression?.replace(/'[^']*'|\s*(==|&&)\s*/gu,
        (text, operator) => operator ? ' ' + operator + ' ' : text);
}

function checkConditions(job, expected) {
    for (const target of [job, ...job.steps]) {
        assert.equal(target['continue-on-error'] ?? false, false);
    }
    for (const step of job.steps) assert.equal(step.run, undefined);
    assert.deepEqual(job.steps.map(step => condition(step.if)), expected);
}

function checkSource(job) {
    assert.equal(condition(job.if),
        "github.event_name == 'workflow_dispatch' && github.repository == 'h1karo/sharecontrol' && " +
        "github.ref == 'refs/heads/release' && github.ref_protected && github.workflow_sha == github.sha");
    const [checkout, source, download] = job.steps;
    assert.equal(checkout.uses, 'actions/checkout@v7');
    assert.deepEqual(actionInputs(checkout), { ref: '${{ github.sha }}', 'persist-credentials': false });
    assert.equal(source.id, 'source');
    assert.equal(download.uses, 'actions/download-artifact@v8');
    assert.deepEqual(actionInputs(download), {
        'github-token': '${{ github.token }}',
        'run-id': '${{ steps.source.outputs.run }}',
        'artifact-ids': '${{ steps.source.outputs.ids }}',
        path: 'verified', 'merge-multiple': true, 'skip-decompress': true, 'digest-mismatch': 'error',
    });
}

// Only the straight-line bodies in promote-rc.yml are supported. Let Node check
// syntax (including statement boundaries) without running or importing anything.
function tokens(script) {
    const parts = script.match(/'(?:\\.|[^'\\])*'|"(?:\\.|[^"\\])*"|\/\/[^\r\n\u2028\u2029]*|\/\*[\s\S]*?\*\/|[\w$]+|=>|\S/gu);
    return (parts ?? []).filter(part => !part.startsWith('//') && !part.startsWith('/*'))
        .map(part => part.replace(/^"(.*)"$/su, "'$1'"));
}

function checkScript(step, name, ...statements) {
    assert.equal(step.uses, 'actions/github-script@v9');
    assert.deepEqual(Object.keys(step.with), ['script']);
    const script = step.with.script;
    assert.doesNotMatch(script, /\$\{\{/u);
    // Match the async function parameters supplied by actions/github-script@v9.
    // Also reserve process and JSON so local bindings cannot redirect selection reads.
    const parameters = 'require, __original_require__, github, octokit, getOctokit, context, core, exec, glob, io';
    assert.doesNotThrow(() => new Script(`async function action(${parameters}, process, JSON) {\n${script}\n}`));

    const actual = tokens(script);
    // The exported operation is fixed. Its local alias and the result and map
    // parameter names must agree with their uses in this step.
    const bindings = new Map();
    const alias = actual[3] === ':' ? ': $operation' : '';
    if (!alias) bindings.set('$operation', name);
    const loadOperation = `const { ${name}${alias} } = await import(process.cwd() + '/.github/scripts/release/promotion.mjs')`;
    let index = 0;
    for (const statement of [loadOperation, ...statements]) {
        for (const expected of tokens(statement)) {
            const value = actual[index++];
            if (expected === '$message') {
                assert.match(value, /^'.*'$/su, statement);
            } else if (expected.startsWith('$')) {
                assert.match(value, /^[a-zA-Z_$][\w$]*$/u, statement);
                if (!bindings.has(expected)) bindings.set(expected, value);
                assert.equal(value, bindings.get(expected), statement);
            } else {
                assert.equal(value, expected, statement);
            }
        }
        if (actual[index] === ';') index++;
    }
    assert.equal(index, actual.length, name + ' has unexpected trailing code');
}

function sourceOutputs(source) {
    return [
        `core.setOutput('run', ${source}.runId)`,
        `core.setOutput('ids', ${source}.artifacts.map($item => $item.id).join(','))`,
    ];
}

const selected = 'JSON.parse(process.env.SELECTION)';

function checkProtectedCall(step, name, assignment = '', ...outputs) {
    checkScript(step, name, assignment + `await $operation(github, context, ${selected})`, ...outputs);
    assert.equal(step.env.SELECTION, undefined);
    assert.equal(binding(step.env.SHARECONTROL_QUALIFICATION_B64), report);
}

// Check each binding by path, including aliases that share a mapping with another step.
function secretPaths(value, path = '') {
    if (value && typeof value === 'object') {
        return Object.entries(value).flatMap(([key, child]) => secretPaths(child, path + '/' + key));
    }
    return /\bsecrets\b/u.test(value) ? [path] : [];
}

test('only the protected job can publish the pinned selection and read the private report', async () => {
    const yaml = await readFile(new URL('../../workflows/promote-rc.yml', import.meta.url), 'utf8');
    const workflow = load(yaml);
    assert.deepEqual(Object.keys(workflow.on), ['workflow_dispatch']);
    const { inputs } = workflow.on.workflow_dispatch;
    assert.deepEqual(Object.keys(inputs), ['candidate']);
    assert.equal(inputs.candidate.required, true);
    assert.equal(inputs.candidate.type, 'string');
    assert.deepEqual(workflow.concurrency, { group: 'promote-rc', 'cancel-in-progress': false });
    assert.deepEqual(workflow.permissions, { contents: 'read', actions: 'read' });
    assert.deepEqual(Object.keys(workflow.jobs).sort(), ['publish', 'select']);
    assert.doesNotMatch(JSON.stringify(workflow), /vars\.|\$\{\{\s*(?:github\.event\.)?inputs\.|gradlew/u);

    const { select, publish } = workflow.jobs;
    checkSource(select);
    assert.equal(select.permissions, undefined);
    assert.equal(select.environment, undefined);
    assert.equal(binding(select.outputs.selection), selection);
    const [, identify, , summary] = select.steps;
    checkConditions(select, [undefined, undefined, undefined, undefined]);
    checkScript(identify, 'selectCandidate',
        'const $result = await $operation(github, context)',
        "core.setOutput('selection', JSON.stringify($result))",
        ...sourceOutputs('$result.source'));
    checkScript(summary, 'summarize', `await $operation(github, context, core, ${selected})`);
    assert.equal(binding(summary.env.SELECTION), selection);

    checkSource(publish);
    assert.equal(publish.needs, 'select');
    assert.equal(publish.environment, 'release-qualification');
    assert.deepEqual(publish.permissions, { contents: 'write', actions: 'read' });
    assert.equal(binding(publish.env.SELECTION), '${{ needs.select.outputs.selection }}');
    const [, authorize, , record, receipt, promote] = publish.steps;
    checkConditions(publish, [
        undefined, undefined, undefined, firstAttempt, firstAttempt, undefined,
    ]);
    checkProtectedCall(authorize, 'authorize', 'const $result = ', ...sourceOutputs('$result'));
    checkProtectedCall(record, 'recordApproval');
    assert.equal(receipt.id, 'receipt');
    assert.equal(receipt.uses, 'actions/upload-artifact@v7');
    assert.deepEqual(actionInputs(receipt), {
        path: '${{ runner.temp }}/promotion-object.txt', archive: false, overwrite: false, 'if-no-files-found': 'error',
    });
    checkProtectedCall(promote, 'promote', 'const $result = ', 'core.info($message + $result)');
    assert.equal(binding(promote.env.APPROVAL_ARTIFACT_ID), '${{ steps.receipt.outputs.artifact-id }}');

    assert.deepEqual(secretPaths(workflow), [1, 3, 5].map(index =>
        '/jobs/publish/steps/' + index + '/env/SHARECONTROL_QUALIFICATION_B64'));
});
