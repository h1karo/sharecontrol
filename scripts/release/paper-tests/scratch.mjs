import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

export async function scratch(t) {
    const directory = await mkdtemp(join(tmpdir(), 'sharecontrol-paper-test-'));
    t.after(() => rm(directory, { recursive: true, force: true }));
    return directory;
}
