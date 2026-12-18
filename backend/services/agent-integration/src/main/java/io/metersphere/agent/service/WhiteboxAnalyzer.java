package io.metersphere.agent.service;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.xml.stream.*;

public final class WhiteboxAnalyzer {
    private WhiteboxAnalyzer() {}

    public record Change(String file, int line, String condition, String data, String suggestion) {}
    public record Manifest(String base, String target, String build, boolean collected, String sha256,
                           List<Change> changes, Map<String,String> exclusions, Integer tests, Integer failed) {}
    public record Request(String projectId, String requestId, String base, String target, String build,
                          Manifest manifest, String xml) {}
    public record Detail(Change change, String state, int coveredBranches, int missedBranches) {}
    public record Report(String requestId, String base, String target, String build, String status,
                         String sha256, Map<String,String> exclusions, Integer tests, Integer failed,
                         int lines, int coveredLines, long coveredBranches, long missedBranches,
                         List<Detail> details) {}

    static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static void require(boolean valid) {
        if (!valid) throw new BusinessGovernanceException("WHITEBOX_INVALID", "请核对提交、构建、变更行、排除清单及 JaCoCo 文件格式");
    }

    private static boolean matches(String value, String regex) {
        return value != null && value.matches(regex);
    }

    private static boolean file(String path) {
        return path != null && path.length() <= 300 && matches(path, "[\\p{L}\\d_$-]+(/[\\p{L}\\d_$-]+)*\\.java");
    }

    private static boolean annotation(String value) {
        return value == null || (value.length() <= 200 && !value.contains("://") && !value.contains("\u0000"));
    }

    public static Report analyze(Request r) {
        final String commit = "(?:[a-f0-9]{40}|[a-f0-9]{64})";
        require(matches(r.base, commit) && matches(r.target, commit) && !r.base.equals(r.target)
            && matches(r.build, "[A-Za-z0-9_.:-]{1,100}") && r.manifest != null
            && (r.xml == null || r.xml.length() <= 10_000_000));
        Manifest m = r.manifest;
        require(m.changes != null && m.changes.size() <= 5000 && m.exclusions != null && m.exclusions.size() <= 1000);
        require((m.tests == null && m.failed == null) || (m.failed != null && m.tests != null
            && m.failed >= 0 && m.tests >= m.failed));
        m.exclusions.forEach((path, rule) -> require(file(path) && matches(rule,"[\\p{L}\\d_$*/. -]{1,200}")));
        Map<String,Set<Integer>> wanted = new HashMap<>();
        for (Change change : m.changes) {
            require(change != null && file(change.file) && change.line > 0 && annotation(change.condition)
                && annotation(change.data) && annotation(change.suggestion)
                && wanted.computeIfAbsent(change.file, key -> new HashSet<>()).add(change.line));
        }
        if (!r.base.equals(m.base) || !r.target.equals(m.target) || !r.build.equals(m.build))
            throw new BusinessGovernanceException("WHITEBOX_BUILD_CONFLICT", "CI 提交或构建标识与预期不一致，请重新选择清单");

        String hash = r.xml == null || r.xml.isBlank() ? null : digest(r.xml);
        if (hash != null && !hash.equals(m.sha256))
            throw new BusinessGovernanceException("WHITEBOX_DIGEST_CONFLICT", "JaCoCo 文件摘要与 CI 清单不一致");
        Coverage coverage = hash == null || !m.collected ? new Coverage() : parse(r.xml, wanted);
        boolean collected = m.collected && coverage.session && coverage.hasLines;
        List<Detail> details = new ArrayList<>();
        int lines = 0, hit = 0;
        long covered = 0, missed = 0;
        boolean unknown = false;
        for (Change c : m.changes) {
            String state;
            int cb = 0, mb = 0;
            if (m.exclusions.containsKey(c.file)) state = "EXCLUDED";
            else if (!collected) state = "UNKNOWN";
            else if (!coverage.files.containsKey(c.file) || coverage.ambiguous.contains(c.file)) {
                unknown = true;
                state = "UNMAPPED";
            } else {
                Counts counts = coverage.files.get(c.file).get(c.line);
                if (counts == null) state = "NON_EXECUTABLE";
                else {
                    lines++;
                    if (counts.hit) hit++;
                    state = counts.hit ? "COVERED" : "MISSED";
                    covered += cb = counts.cb;
                    missed += mb = counts.mb;
                }
            }
            details.add(new Detail(c, state, cb, mb));
        }
        String status = !m.collected ? "COLLECTION_FAILED" : hash == null ? "MISSING" :
            !collected ? "COLLECTION_FAILED" : unknown ? "UNMAPPED" : lines == 0 ? "NOT_APPLICABLE" : "MEASURED";
        return new Report(r.requestId, r.base, r.target, r.build, status, hash, m.exclusions,
            m.tests, m.failed, lines, hit, covered, missed, details);
    }

    private record Counts(boolean hit, int cb, int mb) {}
    private static final class Coverage {
        boolean session, hasLines;
        final Map<String,Map<Integer,Counts>> files = new HashMap<>();
        final Set<String> ambiguous = new HashSet<>();
    }

    private static int number(XMLStreamReader xml, String key) {
        String value = xml.getAttributeValue(null, key);
        require(matches(value, "[0-9]{1,9}"));
        return Integer.parseInt(value);
    }

    // JaCoCo emits a public DTD. Never load it or resolve entities from the uploaded document.
    private static Coverage parse(String input, Map<String,Set<Integer>> wanted) {
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        Coverage result = new Coverage();
        try {
            XMLStreamReader x = factory.createXMLStreamReader(new StringReader(input));
            Deque<String> stack = new ArrayDeque<>();
            String pkg = null, path = null;
            long covered = 0, missed = 0;
            boolean branchCounter = false;
            while (x.hasNext()) {
                int event = x.next();
                if (event == XMLStreamConstants.END_ELEMENT) {
                    if ("sourcefile".equals(stack.pop()) && wanted.containsKey(path)
                        && !branchCounter && covered + missed > 0) result.ambiguous.add(path);
                    continue;
                }
                if (event != XMLStreamConstants.START_ELEMENT) continue;
                String tag = x.getLocalName(), parent = stack.peek();
                require(stack.size() < 40 && (parent != null || tag.equals("report")));
                stack.push(tag);
                switch (tag) {
                    case "sessioninfo" -> {
                        require("report".equals(parent) && x.getAttributeValue(null,"id") != null
                            && matches(x.getAttributeValue(null,"start"), "\\d{1,19}")
                            && matches(x.getAttributeValue(null,"dump"), "\\d{1,19}"));
                        result.session = true;
                    }
                    case "package" -> {
                        require("report".equals(parent) || "group".equals(parent));
                        pkg = x.getAttributeValue(null,"name");
                        require(pkg != null);
                    }
                    case "sourcefile" -> {
                        require("package".equals(parent) && x.getAttributeValue(null,"name") != null);
                        path = (pkg.isEmpty() ? "" : pkg + "/") + x.getAttributeValue(null,"name");
                        if (wanted.containsKey(path) && result.files.putIfAbsent(path,new HashMap<>()) != null)
                            result.ambiguous.add(path);
                        covered = missed = 0;
                        branchCounter = false;
                    }
                    case "line" -> {
                        require("sourcefile".equals(parent));
                        int line = number(x,"nr"), ci = number(x,"ci"), mi = number(x,"mi");
                        int cb = number(x,"cb"), mb = number(x,"mb");
                        require(line > 0 && ci + mi > 0 && (cb == 0 || ci > 0));
                        result.hasLines = true;
                        covered += cb;
                        missed += mb;
                        if (wanted.containsKey(path) && wanted.get(path).contains(line)
                            && result.files.get(path).putIfAbsent(line,new Counts(ci > 0,cb,mb)) != null)
                            result.ambiguous.add(path);
                    }
                    case "counter" -> {
                        if ("sourcefile".equals(parent) && "BRANCH".equals(x.getAttributeValue(null,"type"))) {
                            branchCounter = true;
                            if (wanted.containsKey(path) && (covered != number(x,"covered") || missed != number(x,"missed")))
                                result.ambiguous.add(path);
                        }
                    }
                    default -> { if ("report".equals(tag)) require(parent == null); }
                }
            }
            x.close();
            return result;
        } catch (XMLStreamException error) {
            throw new BusinessGovernanceException("WHITEBOX_XML_INVALID", "无法解析 JaCoCo XML，请检查文件是否完整", error);
        }
    }
}
