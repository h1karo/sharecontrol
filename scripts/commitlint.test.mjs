import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import test from "node:test";

const header = "ci: check link width";
const url = "https://example.org/" + "a".repeat(75);
const link = `[**notes**](${url})`;
const body = (line) => `${header}\n\n${line}`;

for (const [name, message, errorLine] of [
  ["72-character header", header.padEnd(72, "x")],
  ["link in header", `${header} ${link}`, 1],
  ["72 visible body characters", body("x".repeat(67) + link)],
  ["73 visible body characters", body("x".repeat(68) + link), 3],
  ["multiple links", body(`${link} and ${link}`)],
  ["link after GPG diagnostic", body(`Read docs.\ngpg: note\n${link}`)],
  ["multiline label", body("[`x\n" + "a".repeat(73) + "`](url)"), 4],
  ["line break entity in label", body("[a&NewLine;" + "b".repeat(73) + "](url)"), 3],
  ["entity before physical newline", body("[" + "a".repeat(71) + "&NewLine;bc\nx](url)"), 3],
  ["two 72-character label lines", body("[" + "a".repeat(70) + "&NewLine;bc\n" + "x".repeat(72) + "](url)")],
  ["bare URL", body(url), 3],
  ["literal link in code", body("`" + link + "`"), 3],
  ["link in footer", body(`Read ${link}.\n\nReviewed-by: ${link}`), 5],
]) {
  test(name, () => {
    const result = spawnSync(process.execPath, ["node_modules/@commitlint/cli/cli.js"], {
      input: message, encoding: "utf8",
    });
    assert.equal(result.status, errorLine ? 1 : 0, result.stdout + result.stderr);
    if (errorLine) assert.match(result.stdout, new RegExp(`line ${errorLine} exceeds 72 characters`));
  });
}

for (const [message, status] of [
  ["Merge release into feat/block-structures-and-transformations", 0],
  ["Merge branch 'release' into feat/topic", 0],
  ["Merge remote-tracking branch 'origin/release' into feat/topic", 0],
  ["Merge pull request #161 from h1karo/feat/topic\r\n\r\nProtect multipart blocks", 0],
  ["Merge commit 'ca94dbb'", 0],
  ["Merge tag 'v3.0.0'", 0],
  ["Merge strategy documentation", 1],
  ["Revert \"old change\"", 1],
  ["fixup! test: add checks", 1],
  ["squash! test: add checks", 1],
  ["v3.0.0", 1],
]) {
  test(`check commit subject ${message.split(/\r?\n/, 1)[0]}`, () => {
    const result = spawnSync(process.execPath, ["node_modules/@commitlint/cli/cli.js"], {
      input: message, encoding: "utf8",
    });
    assert.equal(result.status, status, result.stdout + result.stderr);
  });
}
