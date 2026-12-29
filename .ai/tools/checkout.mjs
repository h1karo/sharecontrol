import fs from "node:fs";
import path from "node:path";
import { hasMarkdownFragment } from "./markdown.mjs";

export function contained(parent, candidate) {
  const relative = path.relative(parent, candidate);
  return relative === "" || (relative !== ".." && !relative.startsWith(".." + path.sep) && !path.isAbsolute(relative));
}

function resolveInclude(root, parts, value, reject) {
  const absolute = path.resolve(root, ...parts);
  if (!contained(root, absolute)) reject("include target " + JSON.stringify(value) + " escapes the checkout");
  let real;
  try {
    real = fs.realpathSync(absolute);
  } catch {
    reject("include target " + JSON.stringify(value) + " does not exist");
  }
  if (!contained(root, real)) reject("include target " + JSON.stringify(value) + " resolves outside the checkout");
  let privateDirectory = path.join(root, ".local");
  try {
    privateDirectory = fs.realpathSync(privateDirectory);
  } catch {}
  if (contained(path.join(root, ".local"), absolute) || contained(privateDirectory, real)) {
    reject("include target " + JSON.stringify(value) + " resolves to private .local checkout artifacts");
  }
  let stat;
  try {
    stat = fs.statSync(real);
  } catch {
    reject("include target " + JSON.stringify(value) + " could not be inspected");
  }
  if (!stat.isFile()) reject("include target " + JSON.stringify(value) + " is not a regular file");
  return real;
}

/** Validate a rule document before reading a heading. The caller throws a field-specific error. */
export function validateInclude(root, value, reject) {
  if (typeof value !== "string" || !value.trim()) reject("must be a non-empty repo-relative Markdown path");
  const include = value.trim().replace(/\\/g, "/");
  const hash = include.indexOf("#");
  const target = hash < 0 ? include : include.slice(0, hash);
  const fragment = hash < 0 ? "" : include.slice(hash + 1);
  if (!target || (hash >= 0 && !fragment)) reject("invalid include target " + JSON.stringify(value));
  if (path.posix.isAbsolute(target) || /^[a-z]:/i.test(target) || target.startsWith("//")) {
    reject("include target " + JSON.stringify(value) + " must be repo-relative");
  }
  const parts = target.split("/");
  if (!target.toLowerCase().endsWith(".md") || parts.some((part) => !part || part === "." || part === "..")) {
    reject("include target " + JSON.stringify(value) + " must be a normalized .md path");
  }
  if (parts[0].toLowerCase() === ".local") {
    reject("include target " + JSON.stringify(value) + " points into private .local checkout artifacts");
  }

  const real = resolveInclude(root, parts, value, reject);
  if (fragment && !hasMarkdownFragment(fs.readFileSync(real, "utf8"), fragment)) {
    reject("include heading fragment " + JSON.stringify(fragment) + " was not found in " + JSON.stringify(target));
  }
  return hash < 0 ? target : target + "#" + fragment;
}
