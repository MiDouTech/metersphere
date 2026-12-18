package io.metersphere.agent.service;

import java.io.IOException;
import java.util.*;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

public final class QualityEvidence {
    private QualityEvidence() {}

    public record ApiSummary(String scenarioId,String environmentId,String snapshotSha256,int requests,
                             int httpErrors,int mismatches,int unknown,int assertions,int assertionFailures,
                             int failures,boolean incomplete,boolean nodeFailure) {}

    private static int metric(com.fasterxml.jackson.databind.JsonNode node,String key) {
        var value=node.path(key);
        check(value.isIntegralNumber() && value.canConvertToInt() && value.intValue()>=0 && value.intValue()<=1_000_000);
        return value.intValue();
    }

    private static ApiSummary apifox(Input input) {
        try {
            check(input.actual()!=null && input.actual().length()<=65536);
            var report=new com.fasterxml.jackson.databind.ObjectMapper()
                .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .readTree(input.actual());
            check(input.projectId()!=null && input.projectId().equals(report.path("projectId").textValue()));
            for(String key:List.of("scenarioId","environmentId"))
                check(report.path(key).isTextual() && report.path(key).asText().matches("[a-zA-Z0-9_-]{1,128}"));
            for(String key:List.of("snapshotSha256","reportSha256","approvalHash","cliSha256"))
                check(report.path(key).isTextual() && report.path(key).asText().matches("[a-f0-9]{64}"));
            for(String key:List.of("incomplete","nodeFailure","engineError"))
                check(report.path(key).isBoolean());
            var steps=report.path("steps");
            check(steps.isArray() && steps.size()<=100);
            boolean incomplete=report.path("incomplete").booleanValue() || steps.isEmpty();
            var stats=report.path("stats");
            for(String key:List.of("assertions","requests","steps")) {
                var row=stats.path(key);
                int total=metric(row,"total"), failed=metric(row,"failed"), pending=row.has("pending")?metric(row,"pending"):0;
                check(failed+pending<=total);
                incomplete |= pending>0 || (!key.equals("assertions") && total!=steps.size());
            }
            int http=0, mismatch=0, unknown=0;
            for(var step:steps) {
                if(step.path("httpStatus").isNull()) incomplete=true;
                else {
                    int status=metric(step,"httpStatus");
                    check(status>=100 && status<=599);
                    if(status<200 || status>=300) http++;
                }
                switch(step.path("businessCode").asText()) {
                    case "MISMATCH" -> mismatch++;
                    case "UNKNOWN" -> unknown++;
                    case "MATCH" -> check(!step.path("httpStatus").isNull());
                    default -> throw invalid();
                }
            }
            var assertions=stats.path("assertions");
            int failures=metric(report,"failureCount");
            boolean node=report.path("engineError").booleanValue() || report.path("nodeFailure").booleanValue()
                    || (metric(report,"exitCode")!=0 && failures==0);
            return new ApiSummary(report.path("scenarioId").asText(),report.path("environmentId").asText(),
                    report.path("snapshotSha256").asText(),steps.size(),http,mismatch,unknown,
                    metric(assertions,"total"),metric(assertions,"failed"),failures,incomplete,node);
        } catch(IOException | BusinessGovernanceException e) {
            throw new BusinessGovernanceException("QUALITY_INVALID","请核对 CLI 摘要格式及项目，勿上传原始响应报告。");
        }
    }

    public record Input(String projectId, String kind, String reference, String actual, String column) {}
    public record Difference(int expected, int actual, int missing, int extra, int duplicateRows,
                             List<String> missingSample, List<String> extraSample, List<String> duplicateSample) {}
    public record Timing(int count, long p95Ms, long maxMs, int record) {}
    public record Samples(int count, int errors, long durationMs, long p95Ms, long p99Ms, double samplesPerSecond,
                          @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS)
                          Map<String,Timing> timings, List<Map<String,Object>> slowest) {}

    private static final List<String> TIMING_COLUMNS = List.of("Connect", "Latency", "gcPauseMs", "sqlDurationMs");

    private static final class TimingStats {
        private final List<Long> values = new ArrayList<>();
        private long max = -1;
        private int record;

        void accept(long ms, int index) {
            values.add(ms);
            if (ms > max) {
                max = ms;
                record = index;
            }
        }

        Timing summarize() {
            values.sort(null);
            return new Timing(values.size(), values.get((values.size()*95-1)/100), max, record);
        }
    }

    private static void check(boolean valid) {
        if (!valid) throw invalid();
    }

    private static BusinessGovernanceException invalid() {
        return new BusinessGovernanceException("QUALITY_INVALID",
                "请检查文件大小、CSV 列名和行完整性。基准编号须唯一，JTL 须包含毫秒时间戳、耗时和成功标志。");
    }

    private static final CSVFormat FORMAT = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true)
            .setAllowDuplicateHeaderNames(false).setAllowMissingColumnNames(false).build();

    private static void read(String content, java.util.function.Consumer<CSVRecord> consume) throws IOException {
        check(content != null && !content.isBlank() && content.length() <= 2_000_000);
        String value = content.charAt(0) == '\ufeff' ? content.substring(1) : content;
        try (var csv = CSVParser.parse(value, FORMAT)) {
            int count = 0;
            for (var row : csv) {
                check(++count <= 50_000 && row.isConsistent() && row.size() <= 128);
                consume.accept(row);
            }
            check(count > 0);
        }
    }

    private static String key(CSVRecord record, String column) {
        String value = record.get(column);
        check(!value.isBlank() && value.length() <= 128 && value.chars().noneMatch(Character::isISOControl));
        return value;
    }

    public static Object analyze(Input request) {
        if ("APIFOX".equals(request.kind())) return apifox(request);
        try {
            if ("JTL".equals(request.kind())) return samples(request.actual());
            check("COMPARE".equals(request.kind()) && request.column() != null &&
                    !request.column().isBlank() && request.column().length() <= 128);
            Set<String> expected = new LinkedHashSet<>(), actual = new LinkedHashSet<>(), duplicates = new LinkedHashSet<>();
            read(request.reference(), row -> check(expected.add(key(row, request.column()))));
            int[] total = {0};
            read(request.actual(), row -> {
                total[0]++;
                String id = key(row, request.column());
                if (!actual.add(id)) duplicates.add(id);
            });
            var missing = expected.stream().filter(id -> !actual.contains(id)).toList();
            var extra = actual.stream().filter(id -> !expected.contains(id)).toList();
            return new Difference(expected.size(), total[0], missing.size(), extra.size(), total[0]-actual.size(),
                    missing.stream().limit(20).toList(), extra.stream().limit(20).toList(), duplicates.stream().limit(20).toList());
        } catch (IOException | IllegalArgumentException | IllegalStateException | java.io.UncheckedIOException e) {
            // Parser errors may contain private row values.
            throw invalid();
        }
    }

    private static Samples samples(String text) throws IOException {
        List<Long> elapsed = new ArrayList<>();
        Map<String,TimingStats> metrics = new LinkedHashMap<>();
        List<Map<String,Object>> slowest = new ArrayList<>();
        LongSummaryStatistics interval = new LongSummaryStatistics();
        int[] errors = {0};
        read(text, row -> {
            long start = Long.parseLong(row.get("timeStamp"));
            long ms = Long.parseLong(row.get("elapsed"));
            String success = row.get("success");
            check(start >= 0 && ms >= 0 && ms <= Long.MAX_VALUE-start &&
                    ("true".equals(success) || "false".equals(success)));
            if ("false".equals(success)) errors[0]++;
            interval.accept(start);
            interval.accept(start + ms);
            elapsed.add(ms);
            int index = elapsed.size();
            // Whitelist numerical fields only. A label or sampler body can contain private data.
            int position = 0;
            while (position < slowest.size() && (long) slowest.get(position).get("elapsed") >= ms) position++;
            Map<String,Object> sample = position < 5 ? new LinkedHashMap<>() : null;
            for (var field : TIMING_COLUMNS) {
                if (!row.isMapped(field) || row.get(field).isBlank()) continue;
                long value = Long.parseLong(row.get(field));
                check(value >= 0);
                metrics.computeIfAbsent(field, ignored -> new TimingStats()).accept(value, index);
                if (sample != null) sample.put(field, value);
            }
            if (sample != null) {
                sample.put("record", index);
                sample.put("elapsed", ms);
                sample.put("success", Boolean.parseBoolean(success));
                slowest.add(position, sample);
                if (slowest.size() > 5) slowest.removeLast();
            }
        });
        long duration = interval.getMax() - interval.getMin();
        check(duration > 0);
        elapsed.sort(null);
        int n = elapsed.size();
        Map<String,Timing> timings = new LinkedHashMap<>();
        metrics.forEach((field, stats) -> timings.put(field, stats.summarize()));
        return new Samples(n, errors[0], duration, elapsed.get((n*95-1)/100),
                elapsed.get((n*99-1)/100), n*1000d/duration, timings, slowest);
    }
}
