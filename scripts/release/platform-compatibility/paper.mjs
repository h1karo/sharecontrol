const paperBuildPattern = /^[1-9]\d*$/u;
const maximumPaperBuild = 2147483647;

export function priorityKey(version) {
    if (typeof version !== 'string' || !paperBuildPattern.test(version) || Number(version) > maximumPaperBuild) {
        return undefined;
    }
    return version;
}
