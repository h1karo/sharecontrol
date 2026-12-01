import { createHash } from 'node:crypto';
import { readFile, writeFile } from 'node:fs/promises';
import { basename } from 'node:path';
import { readAdapters } from '../../../scripts/release/adapters.mjs';

const paper = (await readAdapters()).find(adapter => adapter.id === 'paper');

export function prepareManifest(version, evidence, jarBytes) {
    const digest = createHash('sha256').update(jarBytes).digest('hex');
    if (!jarBytes.length || digest !== evidence.sha256 || evidence.file !== paper.jar) {
        throw new Error('Verified Paper filename or SHA-256 differs from the release artifact');
    }
    if (!/^(?:0|[1-9]\d*)(?:\.(?:0|[1-9]\d*)){2}$/u.test(version) || version !== evidence.version) {
        throw new Error('Verified plugin version differs from the release version');
    }
    if (paper.versions.length !== 1 || evidence.minecraftVersion !== paper.versions[0] ||
        !Number.isInteger(evidence.paperBuild) || evidence.paperBuild <= 0 || evidence.paperBuild > 2147483647 ||
        typeof evidence.javaRuntime !== 'string' ||
        !/^25(?:\.\d+)*(?:-[A-Za-z0-9]+)?(?:\+\d+(?:-[-.A-Za-z0-9]+)?)?$/u.test(evidence.javaRuntime)) {
        throw new Error('Invalid verified Paper environment');
    }
    const { minecraftVersion, paperBuild, javaRuntime } = evidence;
    const manifest = {
        schemaVersion: 1, version, channel: 'stable',
        artifacts: [{
            file: evidence.file, sha256: digest, platform: paper.id, minimumJava: paper.java,
            testedEnvironments: [{ minecraftVersion, paperBuild, javaRuntime }],
        }],
    };
    return Buffer.from(JSON.stringify(manifest, null, 2) + '\n');
}

if (import.meta.main) {
    const [version, evidencePath, jarPath, outputPath] = process.argv.slice(2);
    const evidence = JSON.parse(await readFile(evidencePath, 'utf8'));
    if (basename(jarPath) !== evidence.file) throw new Error('JAR filename differs from evidence');
    await writeFile(outputPath, prepareManifest(version, evidence, await readFile(jarPath)));
}
