import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { makeSkillFixture, runCheck } from "./fixtures/project.mjs";

test("the checker requires the relative skill discovery link even when canonical skills exist", (t) => {
  const root = makeSkillFixture(t);
  const valid = runCheck(root);
  assert.equal(valid.status, 0, valid.output);
  assert.match(valid.output, /\b1 skill\(s\)/);

  fs.unlinkSync(path.join(root, ".agents"));
  const missing = runCheck(root);
  assert.equal(missing.status, 1, missing.output);
  assert.match(missing.output, /ERROR \.agents: missing directory symlink to \.ai/);
});
