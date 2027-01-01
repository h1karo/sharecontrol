import assert from "node:assert/strict";
import fs from "node:fs";
import test from "node:test";
import { makeCheckFixture, put, run, runCheck } from "./fixtures/project.mjs";

test("the normal checker entry point validates README and ROADMAP links", (t) => {
  const root = makeCheckFixture(t);

  const indexed = run(root, "index");
  assert.equal(indexed.status, 0, indexed.output);
  const baseline = runCheck(root);
  assert.equal(baseline.status, 0, baseline.output);

  put(root, "README.md", "# Installation\n\n[Jump to setup](#setup)\n");
  const renamed = runCheck(root);
  assert.notEqual(renamed.status, 0, renamed.output);
  assert.ok(renamed.output.includes('README.md:3: missing heading fragment "setup"'), renamed.output);

  put(root, "README.md", "# Setup\n\n[Jump to setup](#setup)\n");
  put(root, "ROADMAP.md", "# Release roadmap\n\n[Missing criteria](docs/missing-criteria.md)\n");
  const missingRoadmapTarget = runCheck(root);
  assert.notEqual(missingRoadmapTarget.status, 0, missingRoadmapTarget.output);
  assert.ok(missingRoadmapTarget.output.includes('ROADMAP.md:3: broken relative link: "docs/missing-criteria.md"'), missingRoadmapTarget.output);
});

test("the normal checker rejects public links to private or outside paths", (t) => {
  const root = makeCheckFixture(t);
  const outside = put(root, "../../outside.md", "# Outside checkout\n");
  assert.ok(fs.existsSync(outside));
  put(root, "ROADMAP.md", [
    "# Release roadmap",
    "",
    "[Private reference](.local/reference.md)",
    "[Outside reference](../../outside.md)",
    "",
  ].join("\n"));

  const result = runCheck(root);
  assert.notEqual(result.status, 0, result.output);
  assert.ok(result.output.includes('ROADMAP.md:3: shared instructions link to a private checkout artifact: ".local/reference.md"'), result.output);
  assert.ok(result.output.includes('ROADMAP.md:4: local link escapes checkout: "../../outside.md"'), result.output);
});

test("the normal checker validates Markdown issue template links", (t) => {
  const root = makeCheckFixture(t);
  put(root, ".github/ISSUE_TEMPLATE/bug-report.md", "[Troubleshooting](docs/missing-guide.md)\n");

  const result = runCheck(root);
  assert.notEqual(result.status, 0, result.output);
  assert.ok(result.output.includes('.github/ISSUE_TEMPLATE/bug-report.md:1: broken relative link: "docs/missing-guide.md"'), result.output);
});
