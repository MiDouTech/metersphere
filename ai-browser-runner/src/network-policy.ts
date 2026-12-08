import { lookup as dnsLookup } from "node:dns/promises";
import {
  createServer, request as httpRequest, type IncomingHttpHeaders, type IncomingMessage, type ServerResponse,
} from "node:http";
import { BlockList, connect as netConnect, isIP, type Socket } from "node:net";
import type { AddressInfo } from "node:net";
import type { Duplex } from "node:stream";
import type { BrowserContext, Route, WebSocketRoute } from "playwright";
import { assertAllowedUrl, RunnerError } from "./security.js";

export interface ResolvedAddress {
  address: string;
  family: 4 | 6;
}

export type AddressLookup = (hostname: string) => Promise<readonly ResolvedAddress[]>;

const NON_PUBLIC_IPV4 = new BlockList();
for (const [network, prefix] of [
  ["0.0.0.0", 8], ["10.0.0.0", 8], ["100.64.0.0", 10], ["127.0.0.0", 8],
  ["169.254.0.0", 16], ["172.16.0.0", 12], ["192.0.0.0", 24], ["192.0.2.0", 24],
  ["192.88.99.0", 24], ["192.168.0.0", 16], ["198.18.0.0", 15], ["198.51.100.0", 24],
  ["203.0.113.0", 24], ["224.0.0.0", 4], ["240.0.0.0", 4],
] as const) NON_PUBLIC_IPV4.addSubnet(network, prefix, "ipv4");

const PUBLIC_IPV6 = new BlockList();
PUBLIC_IPV6.addSubnet("2000::", 3, "ipv6");
const NON_PUBLIC_IPV6 = new BlockList();
for (const [network, prefix] of [
  ["2001::", 23], ["2001:db8::", 32], ["2002::", 16], ["3fff::", 20],
] as const) NON_PUBLIC_IPV6.addSubnet(network, prefix, "ipv6");

const systemLookup: AddressLookup = async hostname => {
  const addresses = await dnsLookup(hostname, { all: true, verbatim: true });
  return addresses.flatMap(item => item.family === 4 || item.family === 6
    ? [{ address: item.address, family: item.family }] : []);
};

export function isPublicIpAddress(candidate: string): boolean {
  const address = normalizeHostname(candidate).replace(/%.+$/, "");
  const family = isIP(address);
  try {
    if (family === 4) return !NON_PUBLIC_IPV4.check(address, "ipv4");
    if (family === 6) {
      return PUBLIC_IPV6.check(address, "ipv6") && !NON_PUBLIC_IPV6.check(address, "ipv6");
    }
  } catch { /* malformed or unsupported address representations fail closed */ }
  return false;
}

export async function resolvePublicAddress(hostname: string,
                                           lookup: AddressLookup = systemLookup): Promise<ResolvedAddress> {
  const normalized = normalizeHostname(hostname);
  let addresses: readonly ResolvedAddress[];
  const literalFamily = isIP(normalized);
  if (literalFamily === 4 || literalFamily === 6) {
    addresses = [{ address: normalized, family: literalFamily }];
  } else {
    try {
      addresses = await lookup(normalized);
    } catch {
      throw new RunnerError("SECURITY_DNS_RESOLUTION_FAILED", "目标域名解析失败");
    }
  }
  if (addresses.length === 0) {
    throw new RunnerError("SECURITY_DNS_RESOLUTION_FAILED", "目标域名未解析到地址");
  }
  if (addresses.some(item => item.family !== isIP(item.address) || !isPublicIpAddress(item.address))) {
    throw new RunnerError("SECURITY_EGRESS_NOT_ALLOWED", "目标解析到非公共网络地址");
  }
  return addresses.find(item => item.family === 4) ?? addresses[0];
}

export class BrowserNetworkPolicy {
  private readonly server = createServer((request, response) => void this.forwardHttp(request, response));
  private readonly sockets = new Set<Socket>();
  private violationError: RunnerError | undefined;
  private closeContext: (() => void) | undefined;

  private constructor(private readonly allowedOrigins: ReadonlySet<string>) {
    this.server.on("connect", (request, socket, head) => void this.connectTunnel(request, socket, head));
    this.server.on("upgrade", (request, socket, head) => void this.forwardUpgrade(request, socket, head));
    this.server.on("connection", socket => {
      this.sockets.add(socket);
      socket.once("close", () => this.sockets.delete(socket));
    });
    this.server.on("clientError", (_error, socket) => socket.end("HTTP/1.1 400 Bad Request\r\n\r\n"));
  }

  static async create(allowedOrigins: ReadonlySet<string>): Promise<BrowserNetworkPolicy> {
    const policy = new BrowserNetworkPolicy(new Set(allowedOrigins));
    await new Promise<void>((resolve, reject) => {
      const onError = (error: Error) => reject(error);
      policy.server.once("error", onError);
      policy.server.listen(0, "127.0.0.1", () => {
        policy.server.off("error", onError);
        resolve();
      });
    });
    return policy;
  }

  proxyServer(): string {
    const address = this.server.address() as AddressInfo | null;
    if (!address) throw new RunnerError("SECURITY_EGRESS_POLICY_INVALID", "网络访问策略代理未启动");
    return `http://127.0.0.1:${address.port}`;
  }

  async install(context: BrowserContext): Promise<void> {
    this.closeContext = () => void context.close().catch(() => undefined);
    await context.route("**/*", route => this.interceptRequest(route));
    await context.routeWebSocket(/.*/, webSocket => this.interceptWebSocket(webSocket));
  }

  violation(): RunnerError | undefined {
    return this.violationError;
  }

  assertNoViolation(): void {
    if (this.violationError) throw this.violationError;
  }

  async close(): Promise<void> {
    this.closeContext = undefined;
    for (const socket of this.sockets) socket.destroy();
    if (!this.server.listening) return;
    await new Promise<void>(resolve => this.server.close(() => resolve()));
  }

  private async interceptRequest(route: Route): Promise<void> {
    try {
      this.assertNoViolation();
      const request = route.request();
      const url = parseNetworkUrl(request.url(), ["http:", "https:"]);
      if (request.isNavigationRequest() && request.frame().parentFrame() === null) {
        assertAllowedUrl(url.toString(), this.allowedOrigins);
      }
      await resolvePublicAddress(url.hostname);
      this.assertNoViolation();
      await route.continue();
    } catch (cause) {
      this.recordViolation(asPolicyError(cause));
      await route.abort("blockedbyclient").catch(() => undefined);
    }
  }

  private async interceptWebSocket(webSocket: WebSocketRoute): Promise<void> {
    try {
      this.assertNoViolation();
      const url = parseNetworkUrl(webSocket.url(), ["ws:", "wss:"]);
      await resolvePublicAddress(url.hostname);
      this.assertNoViolation();
      webSocket.connectToServer();
    } catch (cause) {
      this.recordViolation(asPolicyError(cause));
      webSocket.close({ code: 1008, reason: "Network policy blocked the destination" });
    }
  }

  private async connectTunnel(request: IncomingMessage, client: Duplex, head: Buffer): Promise<void> {
    try {
      const target = parseAuthority(request.url);
      const destination = await resolvePublicAddress(target.hostname);
      this.assertNoViolation();
      const upstream = netConnect({ host: destination.address, family: destination.family, port: target.port });
      upstream.once("connect", () => {
        client.write("HTTP/1.1 200 Connection Established\r\n\r\n");
        if (head.length > 0) upstream.write(head);
        upstream.pipe(client);
        client.pipe(upstream);
      });
      upstream.once("error", () => client.end("HTTP/1.1 502 Bad Gateway\r\n\r\n"));
      client.once("close", () => upstream.destroy());
    } catch (cause) {
      this.rejectProxyRequest(cause, client);
    }
  }

  private async forwardHttp(request: IncomingMessage, response: ServerResponse): Promise<void> {
    try {
      const url = parseNetworkUrl(request.url, ["http:"]);
      const destination = await resolvePublicAddress(url.hostname);
      this.assertNoViolation();
      const upstream = httpRequest({
        host: destination.address,
        family: destination.family,
        port: url.port ? Number(url.port) : 80,
        method: request.method,
        path: `${url.pathname}${url.search}`,
        headers: proxyHeaders(request.headers, url.host),
      }, upstreamResponse => {
        response.writeHead(upstreamResponse.statusCode ?? 502, upstreamResponse.statusMessage, upstreamResponse.headers);
        upstreamResponse.pipe(response);
      });
      upstream.once("error", () => {
        if (!response.headersSent) response.writeHead(502);
        response.end();
      });
      request.once("aborted", () => upstream.destroy());
      request.pipe(upstream);
    } catch (cause) {
      const error = asPolicyError(cause);
      this.recordViolation(error);
      if (!response.headersSent) response.writeHead(403);
      response.end();
    }
  }

  private async forwardUpgrade(request: IncomingMessage, client: Duplex, head: Buffer): Promise<void> {
    try {
      const url = parseNetworkUrl(request.url, ["http:", "ws:"]);
      const destination = await resolvePublicAddress(url.hostname);
      this.assertNoViolation();
      const upstream = netConnect({
        host: destination.address, family: destination.family, port: url.port ? Number(url.port) : 80,
      });
      upstream.once("connect", () => {
        const headers = proxyHeaders(request.headers, url.host);
        const lines = [`${request.method ?? "GET"} ${url.pathname}${url.search} HTTP/${request.httpVersion}`];
        for (const [name, value] of Object.entries(headers)) {
          for (const item of Array.isArray(value) ? value : [value]) if (item !== undefined) lines.push(`${name}: ${item}`);
        }
        upstream.write(`${lines.join("\r\n")}\r\n\r\n`);
        if (head.length > 0) upstream.write(head);
        upstream.pipe(client);
        client.pipe(upstream);
      });
      upstream.once("error", () => client.end("HTTP/1.1 502 Bad Gateway\r\n\r\n"));
      client.once("close", () => upstream.destroy());
    } catch (cause) {
      this.rejectProxyRequest(cause, client);
    }
  }

  private rejectProxyRequest(cause: unknown, socket: Duplex): void {
    const error = asPolicyError(cause);
    this.recordViolation(error);
    socket.end("HTTP/1.1 403 Forbidden\r\n\r\n");
  }

  private recordViolation(error: RunnerError): void {
    if (this.violationError) return;
    this.violationError = error;
    this.closeContext?.();
  }
}

function normalizeHostname(hostname: string): string {
  return hostname.startsWith("[") && hostname.endsWith("]") ? hostname.slice(1, -1) : hostname;
}

function parseNetworkUrl(rawUrl: string | undefined, protocols: readonly string[]): URL {
  let url: URL;
  try {
    url = new URL(rawUrl ?? "");
  } catch {
    throw new RunnerError("SECURITY_EGRESS_NOT_ALLOWED", "浏览器请求目标无效");
  }
  if (!protocols.includes(url.protocol) || url.username || url.password || !url.hostname) {
    throw new RunnerError("SECURITY_EGRESS_NOT_ALLOWED", "浏览器请求协议不受支持");
  }
  return url;
}

function parseAuthority(authority: string | undefined): { hostname: string; port: number } {
  let url: URL;
  try {
    url = new URL(`http://${authority ?? ""}`);
  } catch {
    throw new RunnerError("SECURITY_EGRESS_NOT_ALLOWED", "代理连接目标无效");
  }
  const port = Number(url.port);
  if (!url.hostname || !Number.isInteger(port) || port < 1 || port > 65_535
      || url.username || url.password || url.pathname !== "/" || url.search || url.hash) {
    throw new RunnerError("SECURITY_EGRESS_NOT_ALLOWED", "代理连接目标无效");
  }
  return { hostname: url.hostname, port };
}

function proxyHeaders(source: IncomingHttpHeaders, host: string): IncomingHttpHeaders {
  const headers: IncomingHttpHeaders = { ...source, host };
  delete headers["proxy-authorization"];
  delete headers["proxy-connection"];
  return headers;
}

function asPolicyError(cause: unknown): RunnerError {
  return cause instanceof RunnerError
    ? cause : new RunnerError("SECURITY_EGRESS_NOT_ALLOWED", "浏览器网络访问策略拒绝了请求", cause);
}
