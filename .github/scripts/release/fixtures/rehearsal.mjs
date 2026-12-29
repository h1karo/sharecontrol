import { createHash } from 'node:crypto';
import { cp, mkdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';

export const paper = {
    id: 'paper', jar: 'ShareControl-Paper26.3.jar', java: 25, minimumJava: 25, versions: ['26.3'],
};
export const jar = Buffer.from('sample');

export function sampleEvidence(version) {
    return {
        version, file: paper.jar, sha256: createHash('sha256').update(jar).digest('hex'),
        testedEnvironments: [{
            minecraftVersion: '26.3', platform: { type: 'paper', version: '265' }, javaRuntime: '25.0.5.1+2-LTS',
        }],
    };
}

export async function writeRehearsal(directory, version) {
    // Resolve the default catalog relative to a disposable copy of the real CLI.
    const root = new URL('../../../../', import.meta.url);
    for (const path of ['.github/scripts/release', 'scripts/release']) {
        await cp(new URL(path, root), join(directory, path), { recursive: true });
    }
    await mkdir(join(directory, 'platforms'));
    const expanded = { ...paper, versions: ['26.3', '26.4'] };
    await writeFile(join(directory, 'platforms/adapters.json'), JSON.stringify([expanded]));
    await writeFile(join(directory, 'adapters.json'), JSON.stringify([paper]));
    await writeFile(join(directory, paper.jar), jar);
    await writeFile(join(directory, 'sharecontrol-evidence.json'), JSON.stringify(sampleEvidence(version)));
}

if (import.meta.main) {
    const [directory, version] = process.argv.slice(2);
    if (!directory || !version) throw new Error('Expected rehearsal directory and version');
    await mkdir(directory);
    await writeRehearsal(directory, version);
}
