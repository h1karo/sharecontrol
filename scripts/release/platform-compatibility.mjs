import { priorityKey as paperPriorityKey } from './platform-compatibility/paper.mjs';

const policies = new Map([['paper', paperPriorityKey]]);

export function platformPriorityKey(type, version) {
    const policy = policies.get(type);
    if (policy) return policy(version);
    return typeof version === 'string' && version.trim().length > 0 ? version : undefined;
}
