// Defense in depth for the pinned Node CLI, in addition to validating the entire snapshot.
// Run in the child before Apifox loads, without inheriting the parent process environment.
import net = require("node:net");
import child = require("node:child_process");
import { syncBuiltinESMExports } from "node:module";

const allowed = new Set(JSON.parse(process.env.MSP_LOOPBACK_PORTS ?? "[]"));
const connect = net.Socket.prototype.connect;
function deny(): never { throw Error("APIFOX_OFFLINE_ONLY"); }
Object.defineProperty(net.Socket.prototype, "connect", {
  value(this: net.Socket, ...args: unknown[]) {
    const target = Array.isArray(args[0]) ? args[0][0] : args[0];
    if (!target || typeof target !== "object" || "path" in target && target.path
      || !("host" in target) || target.host !== "127.0.0.1"
      || !("port" in target) || !allowed.has(String(target.port))) deny();
    return Reflect.apply(connect, this, args);
  },
});
for (const action of ["spawn", "execFile", "exec", "fork", "spawnSync", "execFileSync", "execSync"]) {
  Object.defineProperty(child, action, { value: deny });
}
syncBuiltinESMExports();
