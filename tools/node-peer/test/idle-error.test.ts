import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { test } from "node:test";

// The process that gets the error: this one belongs to the test runner.
const run = (code: string, message: string) =>
  spawnSync(
    process.execPath,
    [
      "--import",
      new URL("../src/idle-error.ts", import.meta.url).href,
      "--eval",
      `setTimeout(() => { throw Object.assign(new Error(${JSON.stringify(message)}), { code: ${JSON.stringify(code)} }); }, 0);
       setTimeout(() => console.log("goes on"), 50);`,
    ],
    { encoding: "utf8" },
  );

test("the idle error of fetch does not end the process", () => {
  const { status, stdout } = run("UND_ERR_INFO", "socket idle timeout");
  assert.equal(stdout, "goes on\n");
  assert.equal(status, 0);
});

test("another error ends the process, and shows", () => {
  const { status, stdout, stderr } = run("UND_ERR_INFO", "another error");
  assert.equal(stdout, "");
  assert.match(stderr, /another error/);
  assert.equal(status, 1);
});
