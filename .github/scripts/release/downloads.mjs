import { createHash } from 'node:crypto';
import { readdir, readFile, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { prepareManifest, verifiedArtifact } from './manifest.mjs';

export const manifestName = 'sharecontrol-release.json';

export function sha256(bytes) {
    return createHash('sha256').update(bytes).digest('hex');
}

async function readAdapter(directory, existing, adapter, version, requireManifest) {
    const name = adapter.jar;
    const evidenceName = `${name}.evidence.json`;
    const validatedManifestName = `${name}.manifest.json`;
    if (!existing.has(name)) throw new Error(`Missing verified JAR: ${name}`);
    if (!existing.has(evidenceName)) throw new Error(`Missing server verification evidence: ${evidenceName}`);
    if (requireManifest && !existing.has(validatedManifestName)) {
        throw new Error(`Missing validated adapter release manifest: ${validatedManifestName}`);
    }

    const jar = await readFile(join(directory, name));
    const evidence = JSON.parse(await readFile(join(directory, evidenceName), 'utf8'));
    const artifact = verifiedArtifact(version, adapter, evidence, jar);
    const validated = existing.has(validatedManifestName)
        ? await readFile(join(directory, validatedManifestName))
        : undefined;
    return prepareAdapter(version, artifact, jar.length, validated);
}

function prepareAdapter(version, artifact, size, validated) {
    if (validated && !validated.equals(prepareManifest(version, [artifact]))) {
        throw new Error(`Conflicting prepared release asset: ${artifact.file}.manifest.json`);
    }
    const checksum = Buffer.from(`${artifact.sha256} *${artifact.file}\n`);
    return { artifact, checksum, size };
}

function assembleRelease(version, downloads) {
    const assets = [];
    const companions = new Map();
    function addCompanion(name, bytes) {
        companions.set(name, bytes);
        assets.push({ name, size: bytes.length, digest: sha256(bytes) });
    }

    const artifacts = [];
    for (const { artifact, size, checksum } of downloads) {
        artifacts.push(artifact);
        assets.push({ name: artifact.file, size, digest: artifact.sha256 });
        addCompanion(`${artifact.file}.sha256`, checksum);
    }
    // Keep the manifest last so an interrupted upload leaves its draft visibly incomplete.
    addCompanion(manifestName, prepareManifest(version, artifacts));
    return { assets, artifacts, companions };
}

export async function prepareDownloadedArtifacts(adapters, directory, version, { requireManifest = false } = {}) {
    const files = await readdir(directory, { withFileTypes: true });
    const allowedNames = new Set([manifestName, ...adapters.flatMap(({ jar }) => [
        jar, `${jar}.evidence.json`, `${jar}.manifest.json`, `${jar}.sha256`,
    ])]);
    if (files.some(file => !file.isFile() || !allowedNames.has(file.name))) {
        throw new Error('Unexpected file in the verified download directory');
    }

    const existing = new Set(files.map(file => file.name));
    const downloads = [];
    for (const adapter of adapters) {
        const download = await readAdapter(directory, existing, adapter, version, requireManifest);
        downloads.push(download);
        console.error(`Downloaded ${adapter.jar} with SHA-256 ${download.artifact.sha256}`);
    }

    const { assets, artifacts, companions } = assembleRelease(version, downloads);
    const missing = new Map();
    for (const [name, bytes] of companions) {
        if (!existing.has(name)) {
            missing.set(name, bytes);
        } else if (!(await readFile(join(directory, name))).equals(bytes)) {
            throw new Error(`Conflicting prepared release asset: ${name}`);
        }
    }

    async function writeMissingCompanions() {
        for (const [name, bytes] of missing) {
            await writeFile(join(directory, name), bytes, { flag: 'wx' });
        }
    }
    return { assets, artifacts, writeMissingCompanions };
}
