import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { existsSync, readFileSync, statSync } from "node:fs";
import { dirname, relative, resolve, sep } from "node:path";

const files = [...new Set(execFileSync("git", ["ls-files", "--cached", "--others", "--exclude-standard", "-z"], {
  encoding: "utf8",
}).split("\0").filter(Boolean))];
const candidates = new Set(files);
const failures = [];
const privateDirectories = /(^|\/)(docs|\.artifacts|\.tools|node_modules|target|dist|__pycache__|\.cache|coverage|allure-results|allure-report|test-results|playwright-report)(\/|$)/;
const leftovers = /(^|\/)(\.DS_Store|Thumbs\.db|Desktop\.ini)$|\.(log|tmp|bak|orig|rej|pyc|tsbuildinfo)$/i;

function environment(file) {
  if (!existsSync(file)) return {};
  return Object.fromEntries(readFileSync(file, "utf8").split(/\r?\n/).flatMap(line => {
    const match = /^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$/.exec(line);
    if (!match) return [];
    const value = match[2].replace(/^(["'])(.*)\1$/, "$2");
    return [[match[1], value]];
  }));
}

const example = environment(".env.example");
const localSecrets = Object.entries(environment(".env"))
  .filter(([name, value]) => /KEY|TOKEN|PASSWORD|SECRET/.test(name) && value.length >= 8 && value !== example[name])
  .map(([, value]) => value);
const credentialPattern = /-----BEGIN (?:RSA |EC |OPENSSH |ENCRYPTED )?PRIVATE KEY-----|AIza[0-9A-Za-z_-]{30,}|\bsk-or-v1-[0-9a-f]{32,}|\bsk-(?:proj-|svcacct-)?[A-Za-z0-9_-]{40,}|\bgh[pousr]_[A-Za-z0-9]{30,}|\bgithub_pat_[A-Za-z0-9_]{40,}/;

for (const file of files) {
  if (privateDirectories.test(file) || /(^|\/)\.env($|\.(?!example$))/.test(file)) {
    failures.push(`${file}: private or generated path`);
  }
  if (leftovers.test(file)) failures.push(`${file}: temporary file or generated report`);
  if (!existsSync(file)) continue;
  const size = statSync(file).size;
  if (size > 10_000_000) {
    failures.push(`${file}: unexpectedly large file`);
    continue;
  }
  const bytes = readFileSync(file);
  if (localSecrets.some(secret => bytes.includes(secret))) failures.push(`${file}: matches a private local credential`);
  const body = bytes.toString("utf8");
  if (credentialPattern.test(body)) failures.push(`${file}: credential pattern`);
  if (!file.endsWith(".md")) continue;
  for (const [, link] of body.matchAll(/\]\(([^)]+)\)/g)) {
    if (link.startsWith("#") || /^[a-z]+:/i.test(link)) continue;
    const target = resolve(dirname(file), link.split("#")[0]);
    const path = relative(process.cwd(), target).split(sep).join("/");
    if (!existsSync(target) || (!candidates.has(path) && !files.some(candidate => candidate.startsWith(path + "/")))) {
      failures.push(`${file}: local link is missing from the Git candidate set: ${link}`);
    }
  }
}

assert.deepEqual(failures, [], `Share check failed:\n${failures.join("\n")}`);
console.log(`PASS ${files.length} Git candidate files: no private/generated paths, known private credentials, large files or broken local Markdown links. This is a focused check, not a full secret scanner.`);
