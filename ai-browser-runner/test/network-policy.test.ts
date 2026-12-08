import assert from "node:assert/strict";
import test from "node:test";
import { isPublicIpAddress, resolvePublicAddress } from "../src/network-policy.js";
import { resolveTaskAllowedOrigins } from "../src/security.js";

test("rejects non-public IPv4 and IPv6 destination classes", () => {
  for (const address of [
    "127.0.0.1", "10.0.0.1", "100.64.0.1", "169.254.169.254", "172.16.0.1", "192.168.0.1",
    "198.18.0.1", "224.0.0.1", "::1", "::ffff:7f00:1", "fc00::1", "fe80::1", "2001:db8::1",
  ]) assert.equal(isPublicIpAddress(address), false, address);
  assert.equal(isPublicIpAddress("8.8.8.8"), true);
  assert.equal(isPublicIpAddress("2606:4700:4700::1111"), true);
});

test("rejects DNS answers containing any private rebinding address", async () => {
  await assert.rejects(resolvePublicAddress("public.example", async () => [
    { address: "93.184.216.34", family: 4 },
    { address: "127.0.0.1", family: 4 },
  ]), /非公共网络地址/);
  assert.deepEqual(await resolvePublicAddress("public.example", async () => [
    { address: "93.184.216.34", family: 4 },
    { address: "2606:2800:220:1:248:1893:25c8:1946", family: 6 },
  ]), { address: "93.184.216.34", family: 4 });
});

test("uses frozen task origins within runner configuration", () => {
  const configured = new Set(["https://app.example", "https://login.example"]);
  assert.deepEqual([...resolveTaskAllowedOrigins({
    allowedOrigins: ["https://app.example", "https://login.example"],
  }, configured)], [...configured]);
  assert.throws(() => resolveTaskAllowedOrigins({}, configured), /冻结的网络访问范围/);
  assert.throws(() => resolveTaskAllowedOrigins({ allowedOrigins: ["https://other.example"] }, configured),
    /超出 Runner 配置/);
});
