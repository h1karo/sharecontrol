import { coverageKey as paperCoverageKey } from './platform-compatibility/paper.mjs';

const policies = new Map([['paper', paperCoverageKey]]);

export function platformCoverageKey(type, version) {
    const policy = policies.get(type);
    if (policy) return policy(version);
    return typeof version === 'string' && version.trim().length > 0 ? version : undefined;
}
