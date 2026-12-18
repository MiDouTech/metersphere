import { lstat, readFile } from "node:fs/promises";
import { dirname, join, resolve } from "node:path";
import { SaxesParser } from "saxes";

const loadFields = new Map<string, Field>([
  ["ThreadGroup.num_threads", "threads"], ["ThreadGroup.ramp_time", "ramp"],
  ["ThreadGroup.duration", "duration"], ["LoopController.loops", "loops"],
]);
type Field = "threads" | "ramp" | "duration" | "loops";
type Group = Partial<Record<Field, string>>;
const metric = () => ({ property: 0, variable: 0, literal: 0, unknown: 0 });
function classify(value?: string) {
  if (!value) return "unknown";
  if (/^\$\{__(?:P|property)\([A-Za-z0-9_.-]+(?:,[^{}]*)?\)\}$/.test(value)) return "property";
  if (/^\$\{[A-Za-z0-9_.-]+\}$/.test(value)) return "variable";
  return value.includes("${") ? "unknown" : "literal";
}

async function dependencyStatus(dir: string, name: string) {
  // Never resolve network locations, absolute paths, parent segments or dynamic expressions.
  if (!name || name.includes("${") || /[:\x00-\x1f]/.test(name)) return "unverified";
  const parts = name.split(/[\\/]/).filter(p => p !== ".");
  if (!parts.length || parts.some(p => !p || /[. ]$/.test(p) || /^(?:con|prn|aux|nul|com\d|lpt\d)(?:\.|$)/i.test(p)))
    return "unverified";
  let path = dir;
  try {
    for (const [index, part] of parts.entries()) {
      path = join(path, part);
      const stat = await lstat(path);
      if (stat.isSymbolicLink()) return "unverified";
      if (index === parts.length - 1) return stat.isFile() ? "present" : "missing";
      if (!stat.isDirectory()) return "missing";
    }
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") return "missing";
  }
  return "unverified";
}

export async function inspectJmx(file: string) {
  try {
    const path = resolve(file);
    if (!/\.jmx$/i.test(path) || /^[\\/]{2}/.test(path)) throw Error();
    const stat = await lstat(path);
    if (!stat.isFile() || stat.size > 8 * 1024 * 1024) throw Error();
    const xml = new TextDecoder("utf8", { fatal: true }).decode(await readFile(path));
    const parser = new SaxesParser();
    const groups: Group[] = [];
    const coverage = { threads: metric(), ramp: metric(), duration: metric(), loops: metric(), target: metric(), port: metric(), protocol: metric() };
    const dependencies = { present: 0, missing: 0, unverified: 0 };
    const files = new Set<string>();
    const blockers = new Set<string>();
    let elements = 0, samplers = 0, plans = 0, scripts = 0, codeFunctions = 0, customGroups = 0;
    let sensitiveLiterals = 0, fixedPaths = 0, scriptComponents = 0, disabledElements = 0;
    type Node = { tag: string; key: string; text: string; group?: Group; arg?: string; value?: string };
    const stack: Node[] = [];
    parser.on("doctype", () => { throw Error(); });
    parser.on("opentag", tag => {
      if (++elements > 100000 || stack.length >= 128 || (!stack.length && tag.name !== "jmeterTestPlan")) throw Error();
      const node: Node = { tag: tag.name, key: tag.attributes.name || "", text: "" };
      if (tag.name === "TestPlan") plans++;
      if (tag.name.endsWith("ThreadGroup")) {
        node.group = {};
        groups.push(node.group);
        if (!["ThreadGroup", "SetupThreadGroup", "PostThreadGroup"].includes(tag.name)) customGroups++;
      }
      if (tag.name === "HTTPSamplerProxy") samplers++;
      if (/^(?:JavaSampler|SystemSampler|OSProcessSampler|TCPClient|JDBCSampler)$/.test(tag.name)
          || tag.name.includes(".")) blockers.add("CUSTOM_COMPONENT");
      if (tag.attributes.enabled === "false") disabledElements++;
      if (/^(JSR223|BeanShell|BSF)/.test(tag.name)) {
        scriptComponents++;
        blockers.add("SCRIPT_COMPONENT");
      }
      stack.push(node);
    });
    const text = (value: string) => {
      const node = stack.at(-1);
      if (node) node.text += value;
    };
    parser.on("text", text); parser.on("cdata", text);
    parser.on("closetag", () => {
      const node = stack.pop()!;
      const parent = stack.at(-1);
      const name = node.key;
      const value = node.text.trim();
      if (/\$\{__(?:groovy|javaScript|BeanShell|jexl\d*|eval|evalVar)\(/i.test(value)) codeFunctions++;
      if (name === "script" && value) scripts++;
      if (name === "HTTPSampler.domain" && value) coverage.target[classify(value)]++;
      if (name === "HTTPSampler.port" && value) coverage.port[classify(value)]++;
      if (name === "HTTPSampler.protocol" && value) coverage.protocol[classify(value)]++;
      if (name === "HTTPSampler.path" && /^https?:\/\//i.test(value)) fixedPaths++;
      if (name === "filename" && parent && /^(?:CSVDataSet|JSR223|BeanShell|BSF)/.test(parent.tag)
          && (value || parent.tag === "CSVDataSet")) files.add(value);
      if (["File.path", "IncludeController.includepath", "TestPlan.user_define_classpath"].includes(name) && value)
        files.add(value);
      if (parent && /^(?:Header|Argument)\.name$/.test(name)) parent.arg = value;
      if (parent && /^(?:Header|Argument)\.value$/.test(name)) parent.value = value;
      if (node.value && /password|secret|authorization|api[-_]?key|cookie|token/i.test(node.arg || "")
          && classify(node.value) === "literal") sensitiveLiterals++;
      const field = loadFields.get(name);
      const group = field === "loops" && parent?.key === "ThreadGroup.main_controller"
        ? stack.at(-2)?.group : parent?.group;
      if (field && group) {
        if (field in group) blockers.add("AMBIGUOUS_LOAD");
        group[field] = value;
      }
    });
    parser.write(xml).close();
    if (plans !== 1 || !groups.length) blockers.add("PLAN_STRUCTURE");
    if (customGroups) blockers.add("CUSTOM_LOAD");
    if (scripts || codeFunctions) blockers.add("EMBEDDED_CODE");
    if (fixedPaths || coverage.target.literal || coverage.port.literal || coverage.protocol.literal) blockers.add("FIXED_TARGET");
    if (samplers && (!coverage.target.property || coverage.target.variable || coverage.target.unknown))
      blockers.add("TARGET_UNVERIFIED");
    if (sensitiveLiterals) blockers.add("SENSITIVE_LITERAL");
    for (const group of groups) {
      for (const field of ["threads", "ramp", "duration", "loops"] as const) coverage[field][classify(group[field])]++;
      if (Object.values(group).some(v => classify(v) === "literal")) blockers.add("FIXED_LOAD");
      if (classify(group.threads) !== "property" || classify(group.ramp) !== "property"
          || (classify(group.duration) !== "property" && classify(group.loops) !== "property")) blockers.add("LOAD_UNVERIFIED");
    }
    if (files.size > 256 || [...files].some(f => f.length > 1024)) throw Error();
    for (const file of files) dependencies[await dependencyStatus(dirname(path), file)]++;
    if (dependencies.missing || dependencies.unverified) blockers.add("DEPENDENCY_GAP");
    return { mode: "STATIC_ONLY", threadGroups: groups.length, customGroups, httpSamplers: samplers,
      coverage, disabledElements, fixedPaths, scriptComponents, embeddedScripts: scripts, codeFunctions, sensitiveLiterals, dependencies,
      blockers: [...blockers].sort() };
  } catch {
    throw Error("JMX_INSPECTION_FAILED");
  }
}

export async function jmeterCommand(file: string, out: typeof console.log, err: typeof console.error) {
  try {
    const receipt = await inspectJmx(file);
    out(JSON.stringify(receipt));
    return receipt.blockers.length ? 3 : 0;
  } catch {
    err(JSON.stringify({ code: "JMX_INSPECTION_FAILED", stage: "inspect", time: new Date().toISOString(),
      message: "请检查本地 JMX 文件的读取权限、大小及 XML 格式。" }));
    return 1;
  }
}
