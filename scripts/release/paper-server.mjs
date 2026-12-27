import { createHash } from 'node:crypto';
import { createReadStream, createWriteStream } from 'node:fs';
import { copyFile, link, mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { pipeline } from 'node:stream/promises';

const userAgent = 'ShareControl-release-verification (https://github.com/h1karo/sharecontrol)';
const fillUrl = 'https://fill.papermc.io/v3/projects/paper/versions';
const downloadOrigin = 'https://fill-data.papermc.io';

export const minecraftVersionPattern = /^(?:0|[1-9]\d*)(?:\.(?:0|[1-9]\d*)){1,2}$/;

export async function sha256(path) {
    const hash = createHash('sha256');
    for await (const chunk of createReadStream(path)) hash.update(chunk);
    return hash.digest('hex');
}

export async function verifyServerJar(path, build) {
    const digest = await sha256(path);
    if (digest !== build.sha256) {
        throw new Error(
            `Paper ${build.minecraft}-${build.id} SHA-256 mismatch for ${path}: expected ${build.sha256}, got ${digest}`,
        );
    }
}

function validBuildId(id) {
    return Number.isSafeInteger(id) && id > 0;
}

function validatePin(pin, minecraft) {
    const url = typeof pin?.url === 'string' ? URL.parse(pin.url) : null;
    if (pin?.minecraft !== minecraft || !validBuildId(pin?.id) ||
        typeof pin.sha256 !== 'string' || !/^[a-f0-9]{64}$/.test(pin.sha256) ||
        url?.origin !== downloadOrigin || url.username || url.password) {
        throw new Error(`Invalid Paper ${minecraft} stable build or server:default download metadata`);
    }
    return pin;
}

async function paperRequest(request, url, timeout) {
    const response = await request(url, {
        headers: { 'User-Agent': userAgent },
        redirect: 'error',
        signal: AbortSignal.timeout(timeout),
    });
    if (!response.ok || !response.body) {
        throw new Error(`PaperMC returned HTTP ${response.status} ${response.statusText} for ${url}`);
    }
    return response;
}

async function latestStableBuild(minecraft, request) {
    const response = await paperRequest(request, `${fillUrl}/${minecraft}/builds`, 30_000);
    const builds = await response.json();
    if (!Array.isArray(builds)) throw new Error(`Invalid PaperMC build list for Minecraft ${minecraft}`);

    let latest;
    const ids = new Set();
    for (const build of builds) {
        if (!validBuildId(build?.id) || typeof build.channel !== 'string' || !build.channel || ids.has(build.id)) {
            throw new Error(`Invalid PaperMC build list for Minecraft ${minecraft}`);
        }
        ids.add(build.id);
        if (build.channel === 'STABLE' && (!latest || build.id > latest.id)) latest = build;
    }
    if (!latest) throw new Error(`No stable Paper build for Minecraft ${minecraft}`);
    return downloadPin(minecraft, latest);
}

function downloadPin(minecraft, latest) {
    const download = latest.downloads?.['server:default'];
    return validatePin({
        minecraft,
        id: latest.id,
        url: download?.url,
        sha256: typeof download?.checksums?.sha256 === 'string' ? download.checksums.sha256.toLowerCase() : undefined,
    }, minecraft);
}

// Publish only complete files. Concurrent verifiers use the first pin written to the run cache.
async function writeOnce(path, produce) {
    const work = await mkdtemp(join(dirname(path), '.paper-'));
    const temporary = join(work, 'partial');
    try {
        await produce(temporary);
        try {
            await link(temporary, path);
        } catch (error) {
            if (error.code !== 'EEXIST') throw error;
        }
    } finally {
        await rm(work, { recursive: true, force: true });
    }
}

async function resolveBuild(minecraft, cache, request) {
    if (!cache) return latestStableBuild(minecraft, request);
    const path = join(cache, 'build.json');
    let json;
    try {
        json = await readFile(path, 'utf8');
    } catch (error) {
        if (error.code !== 'ENOENT') throw error;
        await writeOnce(path, async temporary => {
            const build = await latestStableBuild(minecraft, request);
            await writeFile(temporary, JSON.stringify(build));
        });
        json = await readFile(path, 'utf8');
    }
    return validatePin(JSON.parse(json), minecraft);
}

async function downloadPaperJar(path, build, request) {
    const response = await paperRequest(request, build.url, 180_000);
    await pipeline(response.body, createWriteStream(path, { flags: 'wx' }));
}

export function paperRuntime(line) {
    return line.match(/\[bootstrap\] Running Java \d+ \([^;]+ (\S+?);/u)?.[1];
}

export const paperFloor = {
    minecraft: '26.3', id: 273, sha256: '2279e4e07120679c8847eee24565b37494b8189b7fd9f33767a3757f2f041364',
};

export function releaseBuilds(latest) {
    if (latest.minecraft !== paperFloor.minecraft) return [latest];
    if (latest.id < paperFloor.id || (latest.id === paperFloor.id && latest.sha256 !== paperFloor.sha256)) {
        throw new Error('Latest stable build conflicts with the Paper floor');
    }
    return latest.id === paperFloor.id ? [latest] : [paperFloor, latest];
}

export async function getFloorJar(destination, request = fetch) {
    const { minecraft, id } = paperFloor;
    const metadata = await paperRequest(request, `${fillUrl}/${minecraft}/builds/${id}`, 30_000);
    const build = await metadata.json();
    const pin = downloadPin(minecraft, build);
    if (build.channel !== 'STABLE' || pin.id !== id || pin.sha256 !== paperFloor.sha256) {
        throw new Error('Unexpected Paper floor metadata');
    }
    await downloadPaperJar(destination, pin, request);
    await verifyServerJar(destination, pin);
}

export async function getPaperJar(minecraft, destination, { cacheDirectory, cachedJar, request = fetch } = {}) {
    if (!minecraftVersionPattern.test(minecraft)) throw new Error(`Invalid Minecraft version: ${minecraft}`);
    const cache = cacheDirectory ? join(cacheDirectory, 'paper', minecraft) : undefined;
    if (cache) await mkdir(cache, { recursive: true });
    const build = await resolveBuild(minecraft, cache, request);
    if (cachedJar) {
        await copyFile(cachedJar, destination);
    } else if (cache) {
        const path = join(cache, 'server.jar');
        try {
            await copyFile(path, destination);
        } catch (error) {
            if (error.code !== 'ENOENT') throw error;
            await writeOnce(path, async temporary => {
                await downloadPaperJar(temporary, build, request);
                await verifyServerJar(temporary, build);
            });
            await copyFile(path, destination);
        }
    } else {
        await downloadPaperJar(destination, build, request);
    }
    await verifyServerJar(destination, build);
    return build;
}
