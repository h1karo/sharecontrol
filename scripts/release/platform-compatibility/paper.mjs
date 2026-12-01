const paperBuildPattern = /^[1-9]\d*$/u;
const maximumPaperBuild = 2147483647;

export function coverageKey(version) {
    if (typeof version !== 'string' || !paperBuildPattern.test(version) || Number(version) > maximumPaperBuild) {
        return undefined;
    }
    // Every tested build covers itself and all higher builds for this Minecraft version.
    return 'paper-build-floor';
}
