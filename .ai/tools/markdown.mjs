import path from "node:path";

/** Resolve a relative Markdown destination; return null for external or site-root URLs. */
export function resolveMarkdownTarget(source, destination) {
  const value = destination.trim();
  if (value.startsWith("//") || value.startsWith("/") || /^[a-z][a-z\d+.-]*:/i.test(value)) return null;

  const hash = value.indexOf("#");
  const beforeFragment = hash < 0 ? value : value.slice(0, hash);
  const query = beforeFragment.indexOf("?");
  const pathPart = query < 0 ? beforeFragment : beforeFragment.slice(0, query);
  const rawFragment = hash < 0 ? "" : value.slice(hash + 1);
  let decodedPath;
  let fragment = rawFragment;
  try {
    decodedPath = pathPart ? decodeURIComponent(pathPart) : "";
    if (rawFragment) decodeURIComponent(rawFragment);
  } catch {
    return { invalid: "invalid percent-encoding in link destination" };
  }
  return {
    target: decodedPath ? path.resolve(path.dirname(source), decodedPath) : path.resolve(source),
    fragment,
  };
}

function decodeEntities(text) {
  const named = { amp: "&", apos: "'", gt: ">", lt: "<", nbsp: " ", quot: '"' };
  return text.replace(/&(#x[\da-f]+|#\d+|[a-z]+);?/gi, (match, entity) => {
    if (entity[0] === "#") {
      const hex = entity[1]?.toLowerCase() === "x";
      const code = Number.parseInt(entity.slice(hex ? 2 : 1), hex ? 16 : 10);
      return Number.isFinite(code) && code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : match;
    }
    return named[entity.toLowerCase()] ?? match;
  });
}

function slug(text) {
  const normalized = decodeEntities(text)
    .replace(/`([^`]*)`/g, "$1")
    .replace(/!?\[([^\]]*)\]\([^)]*\)/g, "$1")
    .replace(/!?\[([^\]]*)\]\[[^\]]*\]/g, "$1")
    .replace(/<[^>]*>/g, "")
    .replace(/\\([\\`*_{}\[\]()#+\-.!])/g, "$1")
    .replace(/(^|\s)_{1,3}(?=\S)/g, "$1")
    .replace(/(?<=\S)_{1,3}(?=\s|$)/g, "")
    .replace(/[*~]/g, "")
    .normalize("NFKC")
    .toLowerCase();
  return normalized.replace(/[^\p{L}\p{M}\p{N}\s_-]/gu, "").trim().replace(/\s/g, "-");
}

function addHeading(ids, counts, text) {
  const base = slug(text);
  if (!base) return;
  let suffix = counts.get(base) ?? 0;
  let id = suffix ? `${base}-${suffix}` : base;
  while (ids.has(id)) {
    suffix += 1;
    id = `${base}-${suffix}`;
  }
  counts.set(base, suffix + 1);
  ids.add(id);
}

function addHtmlAnchors(ids, text) {
  const pattern = /<\s*a\b[^>]*\b(?:id|name)\s*=\s*(?:"([^"]+)"|'([^']+)'|([^\s>]+))/gi;
  for (const match of text.matchAll(pattern)) ids.add(match[1] ?? match[2] ?? match[3]);
}

/** Match GitHub-style heading fragments and explicit local HTML anchors. */
export function hasMarkdownFragment(markdown, requestedFragment) {
  let fragment;
  try {
    fragment = decodeURIComponent(requestedFragment).replace(/^#/, "");
  } catch {
    return false;
  }
  if (!fragment) return true;

  const text = markdown
    .replace(/^---\r?\n[\s\S]*?\r?\n---(?:\r?\n|$)/, (frontmatter) => frontmatter.replace(/[^\r\n]/g, ""))
    .replace(/<!--[\s\S]*?-->/g, (comment) => comment.replace(/[^\r\n]/g, ""));
  const lines = text.split(/\r?\n/);
  const ids = new Set();
  const counts = new Map();
  let fenced = null;
  let previous = null;

  for (let index = 0; index < lines.length; index += 1) {
    const line = lines[index];
    const fence = line.match(/^ {0,3}(`{3,}|~{3,})/);
    if (fenced) {
      if (fence && fence[1][0] === fenced.character && fence[1].length >= fenced.length) fenced = null;
      previous = null;
      continue;
    }
    if (fence) {
      fenced = { character: fence[1][0], length: fence[1].length };
      previous = null;
      continue;
    }

    const codeFree = line.replace(/(`+)[^`]*?\1/g, "");
    addHtmlAnchors(ids, codeFree);
    const atx = line.match(/^ {0,3}#{1,6}[ \t]+(.+)$/);
    if (atx) {
      addHeading(ids, counts, atx[1].replace(/[ \t]+#+[ \t]*$/, ""));
      previous = null;
      continue;
    }
    if (previous !== null && /^ {0,3}(?:=+|-+)\s*$/.test(codeFree)) {
      addHeading(ids, counts, previous);
      previous = null;
      continue;
    }
    previous = line.trim() ? line : null;
  }
  return ids.has(fragment);
}
