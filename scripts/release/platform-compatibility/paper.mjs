import { releaseBuilds } from '../paper-server.mjs';

const paperBuildPattern = /^[1-9]\d*$/u;
const maximumPaperBuild = 2147483647;

export function priorityKey(version) {
    if (typeof version !== 'string' || !paperBuildPattern.test(version) || Number(version) > maximumPaperBuild) {
        return undefined;
    }
    return version;
}

export function verifyPaperServers(versions, servers, environments) {
    if (!Array.isArray(servers) || servers.length !== environments.length) throw new Error('Missing server pins');
    for (const minecraft of versions) {
        const latest = servers.filter(pin => pin.minecraft === minecraft && pin.latest === true);
        if (latest.length !== 1) throw new Error('Expected one latest stable Paper build');
        const expected = releaseBuilds(latest[0]);
        const pins = servers.filter(pin => pin.minecraft === minecraft);
        if (pins.length !== expected.length || pins.some((pin, index) =>
            pin.id !== expected[index].id || pin.sha256 !== expected[index].sha256 ||
            !/^[a-f0-9]{64}$/u.test(pin.sha256) || !Number.isSafeInteger(pin.id) ||
            pin.latest !== (index === pins.length - 1)) || new Set(pins.map(pin => pin.sha256)).size !== pins.length) {
            throw new Error('Unexpected Paper build coverage');
        }
    }
    if (servers.some(({ minecraft, id }, i) => environments[i].minecraftVersion !== minecraft ||
        environments[i].platform.type !== 'paper' || environments[i].platform.version !== String(id) ||
        environments[i].javaRuntime !== environments[0].javaRuntime)) {
        throw new Error('Server pins differ from tested environments');
    }
}
