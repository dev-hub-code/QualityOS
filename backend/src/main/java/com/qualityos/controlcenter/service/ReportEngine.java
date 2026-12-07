package com.qualityos.controlcenter.service;

import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.controlcenter.dto.AnalyticsDtos.DatasetColumn;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Definition;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Filter;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Measure;
import com.qualityos.controlcenter.dto.AnalyticsDtos.ResultColumn;
import com.qualityos.controlcenter.dto.AnalyticsDtos.Series;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Turns a dataset's rows into a report's figures: filters, then either the chosen columns of each row, or one measure
 * for each value of a grouping column. Nothing here reaches the database, and a definition naming a column the dataset
 * does not have is refused before any row is read.
 */
final class ReportEngine {

    private static final List<String> ORDERED = List.of("NUMBER", "MONTH", "DATE");
    private static final List<String> SEGMENT_OPS = List.of("IN_SEGMENT", "NOT_IN_SEGMENT");
    /** Every dataset has these: the month a row belongs to, and the organisation's name. */
    static final String MONTH = "month";
    static final String ORGANISATION = "organisation";
    /** The hidden key of a row's organisation. Not a column: never shown, filtered on or exported. */
    static final String ORGANISATION_KEY = "_org";

    /** A split chart draws at most this many bars or lines: the largest, then the rest together as one. */
    static final int SERIES = 8;

    /**
     * A report's figures: its columns, and every row of them. A split report also has the series its chart draws, and
     * each group's figure for each of them.
     */
    record Table(boolean grouped, String chart, List<ResultColumn> columns, List<List<Object>> rows, int sourceRows,
            List<Series> series, List<List<Object>> chartRows) {

        Table(boolean grouped, String chart, List<ResultColumn> columns, List<List<Object>> rows, int sourceRows) {
            this(grouped, chart, columns, rows, sourceRows, null, null);
        }
    }

    private ReportEngine() {
    }

    /** Fills in what a definition leaves out, and refuses what the dataset cannot answer. */
    static Definition check(Definition definition, List<DatasetColumn> columns) {
        Map<String, DatasetColumn> byName = columns.stream()
                .collect(Collectors.toMap(DatasetColumn::name, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        List<Filter> filters = conditions(definition.filters(), columns, true);
        String chart = definition.chart() == null ? "NONE" : definition.chart();
        String groupBy = definition.groupBy() == null || definition.groupBy().isBlank() ? null : definition.groupBy();
        String splitBy = definition.splitBy() == null || definition.splitBy().isBlank() ? null : definition.splitBy();
        if (definition.forecastMonths() != null && splitBy != null) {
            throw new BusinessRuleException("A forecast follows one line: take away the split to forecast the total.");
        }
        if (definition.forecastMonths() != null && !(MONTH.equals(groupBy) && "LINE".equals(chart)
                && byName.containsKey(MONTH) && "MONTH".equals(byName.get(MONTH).type()))) {
            throw new BusinessRuleException("A forecast follows a line of the dataset's months: group by "
                    + (byName.containsKey(MONTH) ? byName.get(MONTH).label() : "month") + " and draw a line.");
        }
        if (groupBy == null) {
            if (splitBy != null) {
                throw new BusinessRuleException("Group the rows by a column before splitting them by another.");
            }
            if (!"NONE".equals(chart)) {
                throw new BusinessRuleException("A chart needs the rows grouped by a column.");
            }
            List<String> shown = definition.columns() == null || definition.columns().isEmpty()
                    ? List.copyOf(byName.keySet()) : definition.columns();
            shown.forEach(name -> column(byName, name));
            if (shown.stream().distinct().count() != shown.size()) {
                throw new BusinessRuleException("Each column is shown once.");
            }
            return new Definition(shown, filters, null, null, chart, null, null);
        }
        DatasetColumn group = column(byName, groupBy);
        if (splitBy != null) {
            column(byName, splitBy);
            if (splitBy.equals(groupBy)) {
                throw new BusinessRuleException("Split by a different column from the one the rows are grouped by.");
            }
        }
        Measure measure = definition.measure() == null ? new Measure("COUNT", null) : definition.measure();
        if (!"COUNT".equals(measure.fn())) {
            if (measure.column() == null || !"NUMBER".equals(column(byName, measure.column()).type())) {
                throw new BusinessRuleException("Add up, average or compare a column of numbers.");
            }
        } else if (measure.column() != null) {
            column(byName, measure.column());
        }
        if ("LINE".equals(chart) && !List.of("MONTH", "DATE").contains(group.type())) {
            throw new BusinessRuleException("A line follows time: group by a month or a date.");
        }
        return new Definition(List.of(), filters, groupBy, measure, chart, definition.forecastMonths(), splitBy);
    }

    /**
     * Checks conditions on a dataset's columns. A segment is named by its id, on the organisation; a segment's own
     * conditions may not name another segment.
     */
    static List<Filter> conditions(List<Filter> given, List<DatasetColumn> columns, boolean segments) {
        Map<String, DatasetColumn> byName = columns.stream()
                .collect(Collectors.toMap(DatasetColumn::name, Function.identity(), (a, b) -> a, LinkedHashMap::new));
        List<Filter> filters = given == null ? List.of() : given;
        for (Filter filter : filters) {
            DatasetColumn column = column(byName, filter.column());
            boolean ordered = ORDERED.contains(column.type());
            if (SEGMENT_OPS.contains(filter.op())) {
                if (!segments) {
                    throw new BusinessRuleException("A segment is made from the dataset's columns, not other segments.");
                }
                if (!ORGANISATION.equals(column.name()) || !byName.containsKey(MONTH)) {
                    throw new BusinessRuleException("Only the organisation can be in a segment.");
                }
                segmentId(filter);
                continue;
            }
            switch (filter.op()) {
                case "GT", "GTE", "LT", "LTE" -> {
                    if (!ordered) {
                        throw new BusinessRuleException(column.label() + " cannot be compared as more or less.");
                    }
                }
                case "CONTAINS" -> {
                    if (!"TEXT".equals(column.type())) {
                        throw new BusinessRuleException("Only text can be searched for words: " + column.label() + ".");
                    }
                }
                default -> { }
            }
            if (!List.of("EMPTY", "NOT_EMPTY").contains(filter.op())) {
                if (filter.value() == null || filter.value().isBlank()) {
                    throw new BusinessRuleException("Give a value to compare " + column.label() + " with.");
                }
                if ("NUMBER".equals(column.type()) && number(filter.value()) == null) {
                    throw new BusinessRuleException(column.label() + " is compared with a number.");
                }
                if ("BOOLEAN".equals(column.type()) && !List.of("true", "false").contains(filter.value())) {
                    throw new BusinessRuleException(column.label() + " is yes or no.");
                }
            }
        }
        return filters;
    }

    /** The segments a definition's conditions name, in the order they are named. */
    static List<UUID> segments(Definition definition) {
        return definition.filters() == null ? List.of() : definition.filters().stream()
                .filter(filter -> SEGMENT_OPS.contains(filter.op())).map(ReportEngine::segmentId).distinct().toList();
    }

    private static UUID segmentId(Filter filter) {
        try {
            return UUID.fromString(String.valueOf(filter.value()).trim());
        } catch (IllegalArgumentException notAnId) {
            throw new BusinessRuleException("Choose a segment.");
        }
    }

    /** Who is in a segment: the month and organisation key of each row meeting all its conditions. */
    static Set<String> members(List<Filter> conditions, List<DatasetColumn> columns, List<Map<String, Object>> rows) {
        return memberRows(conditions, columns, rows).stream().map(ReportEngine::membership).collect(Collectors.toSet());
    }

    /** The rows that put an organisation in a segment: those of an organisation that meet every condition. */
    static List<Map<String, Object>> memberRows(List<Filter> conditions, List<DatasetColumn> columns,
            List<Map<String, Object>> rows) {
        Map<String, DatasetColumn> byName = columns.stream()
                .collect(Collectors.toMap(DatasetColumn::name, Function.identity()));
        return rows.stream()
                .filter(row -> !empty(row.get(ORGANISATION_KEY)) && !empty(row.get(MONTH)))
                .filter(row -> conditions.stream().allMatch(filter -> matches(row, filter, byName, Map.of())))
                .toList();
    }

    static String membership(Map<String, Object> row) {
        return row.get(MONTH) + "|" + row.get(ORGANISATION_KEY);
    }

    private static DatasetColumn column(Map<String, DatasetColumn> byName, String name) {
        DatasetColumn column = byName.get(name);
        if (column == null) {
            throw new BusinessRuleException("The dataset has no column " + name + ".");
        }
        return column;
    }

    /** Runs a checked definition over the dataset's rows. */
    static Table run(Definition definition, List<DatasetColumn> columns, List<Map<String, Object>> rows) {
        return run(definition, columns, rows, Map.of());
    }

    /** Runs a checked definition, with the members of each segment it names by month and organisation key. */
    static Table run(Definition definition, List<DatasetColumn> columns, List<Map<String, Object>> rows,
            Map<UUID, Set<String>> segments) {
        Map<String, DatasetColumn> byName = columns.stream()
                .collect(Collectors.toMap(DatasetColumn::name, Function.identity()));
        List<Map<String, Object>> kept = rows.stream()
                .filter(row -> definition.filters().stream().allMatch(filter -> matches(row, filter, byName, segments)))
                .toList();
        if (definition.groupBy() == null) {
            List<ResultColumn> shown = definition.columns().stream().map(byName::get)
                    .map(column -> new ResultColumn(column.name(), column.label(), column.type())).toList();
            List<List<Object>> out = kept.stream()
                    .map(row -> shown.stream().map(column -> row.get(column.name())).toList())
                    .toList();
            return new Table(false, "NONE", shown, out, kept.size());
        }
        DatasetColumn group = byName.get(definition.groupBy());
        Measure measure = definition.measure();
        String label = switch (measure.fn()) {
            case "COUNT" -> measure.column() == null ? "Rows" : "Rows with " + byName.get(measure.column()).label();
            case "SUM" -> "Total " + byName.get(measure.column()).label().toLowerCase(Locale.ROOT);
            case "AVG" -> "Average " + byName.get(measure.column()).label().toLowerCase(Locale.ROOT);
            case "MIN" -> "Lowest " + byName.get(measure.column()).label().toLowerCase(Locale.ROOT);
            default -> "Highest " + byName.get(measure.column()).label().toLowerCase(Locale.ROOT);
        };
        if (definition.splitBy() != null) {
            return split(definition.chart(), group, byName.get(definition.splitBy()), measure, label, kept);
        }
        Map<Object, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        kept.forEach(row -> groups.computeIfAbsent(Objects.toString(row.get(group.name()), ""), key -> new ArrayList<>())
                .add(row));
        List<List<Object>> out = new ArrayList<>();
        groups.forEach((key, members) -> {
            List<Object> line = new ArrayList<>();
            line.add(((String) key).isEmpty() ? null : members.getFirst().get(group.name()));
            line.add(measure(measure, members));
            out.add(line);
        });
        Comparator<List<Object>> order = ORDERED.contains(group.type())
                ? Comparator.comparing((List<Object> line) -> line.getFirst(),
                        Comparator.nullsLast((a, b) -> compare(a, b, group.type())))
                : Comparator.comparing((List<Object> line) -> (BigDecimal) line.get(1),
                        Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(line -> Objects.toString(line.getFirst(), ""));
        out.sort(order);
        List<ResultColumn> shown = List.of(new ResultColumn(group.name(), group.label(), group.type()),
                new ResultColumn("value", label, "NUMBER"));
        return new Table(true, definition.chart(), shown, out, kept.size());
    }

    /**
     * Each group's figure for each value of the split column: every pair in the table, and in the chart the largest
     * values, with the rest together as one when there are more than {@link #SERIES}. The rest's figure is worked out
     * from their rows, so an average of them is a true average.
     */
    private static Table split(String chart, DatasetColumn group, DatasetColumn split, Measure measure, String label,
            List<Map<String, Object>> kept) {
        Map<String, List<Map<String, Object>>> bySplit = bucket(kept, split.name());
        Map<String, List<Map<String, Object>>> byGroup = bucket(kept, group.name());
        Map<String, BigDecimal> splitFigures = new HashMap<>();
        bySplit.forEach((key, rows) -> splitFigures.put(key, measure(measure, rows)));
        List<String> ranked = new ArrayList<>(bySplit.keySet());
        ranked.sort(Comparator.comparing((String key) -> splitFigures.get(key),
                Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(Comparator.naturalOrder()));
        List<String> splitOrder = ORDERED.contains(split.type()) ? inOrder(bySplit, split) : ranked;
        boolean other = ranked.size() > SERIES;
        Set<String> charted = Set.copyOf(other ? ranked.subList(0, SERIES - 1) : ranked);
        List<String> seriesKeys = splitOrder.stream().filter(charted::contains).toList();
        List<String> groupOrder;
        if (ORDERED.contains(group.type())) {
            groupOrder = inOrder(byGroup, group);
        } else {
            Map<String, BigDecimal> groupFigures = new HashMap<>();
            byGroup.forEach((key, rows) -> groupFigures.put(key, measure(measure, rows)));
            groupOrder = new ArrayList<>(byGroup.keySet());
            groupOrder.sort(Comparator.comparing((String key) -> groupFigures.get(key),
                    Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(Comparator.naturalOrder()));
        }
        List<List<Object>> rows = new ArrayList<>();
        List<List<Object>> chartRows = new ArrayList<>();
        for (String groupKey : groupOrder) {
            Object groupValue = original(byGroup.get(groupKey), group.name());
            Map<String, List<Map<String, Object>>> inGroup = bucket(byGroup.get(groupKey), split.name());
            for (String splitKey : splitOrder) {
                List<Map<String, Object>> members = inGroup.get(splitKey);
                if (members != null) {
                    rows.add(Arrays.asList(groupValue, original(members, split.name()),
                            measure(measure, members)));
                }
            }
            for (int index = 0; index < seriesKeys.size(); index++) {
                List<Map<String, Object>> members = inGroup.get(seriesKeys.get(index));
                if (members != null) {
                    chartRows.add(Arrays.asList(groupValue, index, measure(measure, members)));
                }
            }
            if (other) {
                List<Map<String, Object>> rest = inGroup.entrySet().stream()
                        .filter(entry -> !charted.contains(entry.getKey()))
                        .flatMap(entry -> entry.getValue().stream()).toList();
                if (!rest.isEmpty()) {
                    chartRows.add(Arrays.asList(groupValue, seriesKeys.size(), measure(measure, rest)));
                }
            }
        }
        List<Series> series = new ArrayList<>(seriesKeys.stream()
                .map(key -> new Series(original(bySplit.get(key), split.name()), false)).toList());
        if (other) {
            series.add(new Series(null, true));
        }
        List<ResultColumn> shown = List.of(new ResultColumn(group.name(), group.label(), group.type()),
                new ResultColumn(split.name(), split.label(), split.type()),
                new ResultColumn("value", label, "NUMBER"));
        return new Table(true, chart, shown, rows, kept.size(), series, chartRows);
    }

    /** Rows by the text of a column's value, in the order first met; an empty value is its own group. */
    private static Map<String, List<Map<String, Object>>> bucket(List<Map<String, Object>> rows, String column) {
        Map<String, List<Map<String, Object>>> out = new LinkedHashMap<>();
        rows.forEach(row -> out.computeIfAbsent(Objects.toString(row.get(column), ""), key -> new ArrayList<>()).add(row));
        return out;
    }

    /** The value the rows of a bucket share, or null for the empty one. */
    private static Object original(List<Map<String, Object>> rows, String column) {
        Object value = rows.getFirst().get(column);
        return empty(value) ? null : value;
    }

    /** A bucket's keys in the column's own order, the empty one last. */
    private static List<String> inOrder(Map<String, List<Map<String, Object>>> buckets, DatasetColumn column) {
        List<String> keys = new ArrayList<>(buckets.keySet());
        keys.sort(Comparator.comparing((String key) -> original(buckets.get(key), column.name()),
                Comparator.nullsLast((a, b) -> compare(a, b, column.type()))));
        return keys;
    }

    private static BigDecimal measure(Measure measure, List<Map<String, Object>> rows) {
        if ("COUNT".equals(measure.fn())) {
            long count = measure.column() == null ? rows.size()
                    : rows.stream().filter(row -> !empty(row.get(measure.column()))).count();
            return BigDecimal.valueOf(count);
        }
        List<BigDecimal> values = rows.stream().map(row -> number(row.get(measure.column()))).filter(Objects::nonNull)
                .toList();
        if (values.isEmpty()) {
            return null;
        }
        return switch (measure.fn()) {
            case "SUM" -> values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            case "AVG" -> values.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                    .divide(BigDecimal.valueOf(values.size()), 2, RoundingMode.HALF_UP);
            case "MIN" -> values.stream().min(Comparator.naturalOrder()).orElseThrow();
            default -> values.stream().max(Comparator.naturalOrder()).orElseThrow();
        };
    }

    private static boolean matches(Map<String, Object> row, Filter filter, Map<String, DatasetColumn> byName,
            Map<UUID, Set<String>> segments) {
        Object value = row.get(filter.column());
        String type = byName.get(filter.column()).type();
        return switch (filter.op()) {
            case "IN_SEGMENT", "NOT_IN_SEGMENT" -> {
                Set<String> members = segments.get(segmentId(filter));
                if (members == null) {
                    throw new IllegalStateException("Segment " + filter.value() + " was not read");
                }
                boolean in = !empty(row.get(ORGANISATION_KEY)) && members.contains(membership(row));
                yield "IN_SEGMENT".equals(filter.op()) == in;
            }
            case "EMPTY" -> empty(value);
            case "NOT_EMPTY" -> !empty(value);
            case "CONTAINS" -> value != null
                    && value.toString().toLowerCase(Locale.ROOT).contains(filter.value().toLowerCase(Locale.ROOT));
            case "EQ" -> !empty(value) && compare(value, filter.value(), type) == 0;
            case "NE" -> empty(value) || compare(value, filter.value(), type) != 0;
            case "GT" -> !empty(value) && compare(value, filter.value(), type) > 0;
            case "GTE" -> !empty(value) && compare(value, filter.value(), type) >= 0;
            case "LT" -> !empty(value) && compare(value, filter.value(), type) < 0;
            default -> !empty(value) && compare(value, filter.value(), type) <= 0;
        };
    }

    private static int compare(Object value, Object other, String type) {
        if ("NUMBER".equals(type)) {
            return number(value).compareTo(number(other));
        }
        if ("TEXT".equals(type)) {
            return value.toString().compareToIgnoreCase(other.toString());
        }
        // Months and dates are ISO text, so they sort as written; yes or no compares as written too.
        return value.toString().compareTo(other.toString());
    }

    private static boolean empty(Object value) {
        return value == null || value.toString().isBlank();
    }

    static BigDecimal number(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(value.toString().trim());
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

    /** The table as CSV. Text that a spreadsheet would run as a formula is kept as text. */
    static String csv(Table table) {
        StringBuilder out = new StringBuilder();
        out.append(table.columns().stream().map(ResultColumn::label).map(ReportEngine::cell)
                .collect(Collectors.joining(","))).append('\n');
        table.rows().forEach(row -> out.append(row.stream().map(ReportEngine::cell).collect(Collectors.joining(",")))
                .append('\n'));
        return out.toString();
    }

    private static String cell(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        String text = value.toString();
        String safe = text.matches("^[=+\\-@\\t\\r].*") ? "'" + text : text;
        return '"' + safe.replace("\"", "\"\"") + '"';
    }
}
