import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { appendFile, readdir } from 'node:fs/promises';
import { join, resolve } from 'node:path';
import { text } from 'node:stream/consumers';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { readAdapters } from '../../../scripts/release/adapters.mjs';

const repositoryRoot = fileURLToPath(new URL('../../../', import.meta.url));
const commitPattern = /^(?:[0-9a-f]{40}|[0-9a-f]{64})$/iu;
const documentationFiles = new Set(['README.md', 'ROADMAP.md', 'AGENTS.md']);
const documentationDirs = ['docs/', '.ai/metadata/', '.ai/rules/', '.ai/skills/'];

function belongsToAdapter(path, { id }) {
    return path.startsWith(`platforms/${id}/`) || path === `scripts/release/check-${id}.mjs` ||
        path === `scripts/release/check-${id}.test.mjs` || path === `scripts/release/${id}-server.mjs` ||
        (id === 'paper' && (path === 'scripts/release/paper-process.mjs' ||
            path.startsWith('scripts/release/paper-tests/') ||
            path === '.github/scripts/release/paper-evidence.test.mjs'));
}

export function selectAdapters(adapters, { mode, paths = [] }) {
    if (mode !== 'changed' && mode !== 'all') throw new Error('Expected changed or all');
    let all = mode === 'all';
    const selected = new Set();
    for (const path of paths) {
        if (documentationFiles.has(path) || documentationDirs.some(dir => path.startsWith(dir))) continue;
        const owner = adapters.find(adapter => belongsToAdapter(path, adapter));
        if (!owner) {
            all = true; // Includes shared modules, build inputs and unrecognized paths.
            break;
        }
        selected.add(owner.id);
    }
    return adapters.filter(adapter => all || selected.has(adapter.id))
        .map((adapter, index) => ({ ...adapter, checkShared: all && index === 0 }));
}

export function validateAdapterInventory(adapters, buildableIds, verifierIds) {
    for (const id of buildableIds) {
        if (!adapters.some(adapter => adapter.id === id)) {
            throw new Error(`Buildable platform ${id} missing from platforms/adapters.json`);
        }
    }
    for (const { id } of adapters) {
        if (!buildableIds.includes(id)) throw new Error(`Adapter ${id} has no buildable platforms/${id} directory`);
        if (!verifierIds.includes(id)) throw new Error(`Missing scripts/release/check-<id>.mjs for adapter ${id}`);
    }
    return adapters;
}

async function checkInventory(adapters) {
    const platforms = join(repositoryRoot, 'platforms');
    const buildable = [];
    for (const entry of await readdir(platforms, { withFileTypes: true })) {
        if (!entry.isDirectory()) continue;
        const files = await readdir(join(platforms, entry.name));
        if (files.includes('build.gradle.kts') || files.includes('build.gradle')) buildable.push(entry.name);
    }
    const scripts = await readdir(join(repositoryRoot, 'scripts/release'));
    const verifiers = adapters.filter(({ id }) => scripts.includes(`check-${id}.mjs`));
    validateAdapterInventory(adapters, buildable, verifiers.map(adapter => adapter.id));
}

export async function changedPaths(base, head, range = 'two-dot', cwd = process.cwd()) {
    if (range !== 'two-dot' && range !== 'three-dot') throw new Error('Expected two-dot or three-dot diff');
    if (!commitPattern.test(base) || !commitPattern.test(head)) throw new Error('Expected base and head commit SHAs');
    const comparison = range === 'three-dot' ? [`${base}...${head}`] : [base, head];
    const child = spawn('git', ['diff', '--no-renames', '--no-ext-diff', '--name-only', '-z', ...comparison, '--'],
        { cwd, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
    const [stdout, stderr, [code]] = await Promise.all([text(child.stdout), text(child.stderr), once(child, 'close')]);
    if (code !== 0) throw new Error(stderr.trim() || `git diff exited with status ${code}`);
    return stdout.split('\0').filter(Boolean);
}

async function main([mode, base, head, range = 'two-dot', ...extra]) {
    const adapters = await readAdapters();
    await checkInventory(adapters);
    let paths = [];
    if (mode === 'changed' && base !== undefined && head !== undefined && !extra.length) {
        if (range !== 'two-dot' && range !== 'three-dot') throw new Error('Expected two-dot or three-dot diff');
        try {
            paths = await changedPaths(base, head, range);
        } catch (error) {
            console.error(`Cannot determine changed paths; checking every adapter. ${error.message}`);
            mode = 'all';
        }
    } else if (mode !== 'all' || base !== undefined) {
        throw new Error('Usage: adapter-matrix.mjs all | changed <base-sha> <head-sha> [two-dot|three-dot]');
    }
    const include = selectAdapters(adapters, { mode, paths });
    await appendFile(process.env.GITHUB_OUTPUT, `matrix=${JSON.stringify({ include })}\nhas-adapters=${include.length > 0}\n`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
    main(process.argv.slice(2)).catch(error => {
        console.error(error.message);
        process.exitCode = 1;
    });
}
