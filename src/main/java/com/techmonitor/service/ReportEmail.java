package com.techmonitor.service;

import com.techmonitor.domain.*;
import com.techmonitor.dto.Api.Report;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.util.UriUtils;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Map.entry;
import static java.util.stream.Collectors.joining;

/** Renders the same responsive email for a pending batch and for a scheduled status update. */
final class ReportEmail {
    private static final String REVIEW = template("review");
    private static final String CARD = template("recommendation");
    private static final Pattern FIELD = Pattern.compile("\\{\\{([a-zA-Z]+)}}");
    private static final Pattern LOCATION = Pattern.compile("(L[0-9]+) @ ([a-f0-9]{40})");
    private static final Pattern GITHUB_ISSUE = Pattern.compile(
            "\\[#([0-9]+)]\\((https://github\\.com/[\\w-]+/[\\w.-]+/(?:issues|pull)/\\1)\\)");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM uuuu", Locale.ENGLISH);
    private static final String AI_PREFIX = "AI recommendation — ";
    private static final String EXCERPT = "\nRelease note excerpt — ";

    private ReportEmail() {}

    static Report render(String name, LocalDate date, int checked, List<Recommendation> rows) {
        int count = rows.size();
        String subject = name + " | Stack review | " + date + " (" + count + ")";
        var sorted = rows.stream().sorted(Comparator.comparing(Recommendation::getPriority)).toList();
        long urgent = sorted.stream().filter(r -> r.getPriority().compareTo(Priority.HIGH) <= 0).count();
        String lead;
        String summary;
        if (sorted.isEmpty()) {
            lead = "No new recommendations.";
            summary = checked == 0 ? "No updates were checked in this scan."
                    : "This report excludes previously reviewed changes.";
        } else {
            var first = sorted.getFirst();
            lead = "Review " + technology(first) + " first.";
            summary = switch (first.getPriority()) {
                case CRITICAL -> "Check the advisory today and confirm whether your project is affected.";
                case HIGH -> "Test the move from " + first.getCurrentVersion() + " to "
                        + first.getRecommendedVersion() + " in staging today.";
                default -> "No high or critical changes surfaced. Plan the next test in staging.";
            };
        }
        String preview = lead + " " + checked + (checked == 1 ? " update checked" : " updates checked")
                + " · " + count + " to review.";
        String body = fill(REVIEW, Map.of(
                "preview", preview, "date", DATE.format(date), "project", name,
                "checked", checked, "count", count, "urgent", urgent, "lead", lead, "summary", summary,
                "cards", new Markup(sorted.stream().map(ReportEmail::card).collect(joining()))));
        return new Report(count > 0, subject, body, count);
    }

    private static String technology(Recommendation row) {
        String name = row.getRelease().getTechnology();
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "spring boot" -> "Spring Boot";
            case "spring security" -> "Spring Security";
            case "spring ai" -> "Spring AI";
            case "openjdk" -> "OpenJDK";
            case "mysql" -> "MySQL";
            case "docker" -> "Docker";
            case "hibernate" -> "Hibernate";
            case "react" -> "React";
            case "aws sdk java v2" -> "AWS SDK for Java v2";
            default -> name;
        };
    }

    private record Badge(String color, String tint) {}

    private static String card(Recommendation row) {
        var badge = switch (row.getPriority()) {
            case CRITICAL -> new Badge("#aa1630", "#ffe6ec");
            case HIGH -> new Badge("#8b4707", "#fff0d4");
            case MEDIUM -> new Badge("#164fa7", "#e7f0ff");
            case LOW -> new Badge("#435166", "#edf0f6");
        };
        String reason = row.getReasonSummary();
        boolean ai = reason.startsWith(AI_PREFIX);
        String[] parts = reason.split(EXCERPT, 2);
        String steps = row.getMigrationSteps().lines().map(step -> "<li>" + escape(step) + "</li>").collect(joining());
        boolean advisory = row.getRelease().getUpdateType() == UpdateType.SECURITY;
        return fill(CARD, Map.ofEntries(
                entry("technology", technology(row)), entry("priority", row.getPriority()),
                entry("color", badge.color()), entry("tint", badge.tint()),
                entry("current", row.getCurrentVersion()), entry("proposed", row.getRecommendedVersion()),
                entry("reviewLabel", ai ? "AI recommendation" : "Review note"),
                entry("action", ai ? parts[0].substring(AI_PREFIX.length()) : parts[0]),
                entry("evidence", parts.length == 1 ? "" : evidence(parts[1])), entry("benefit", row.getExpectedBenefits()),
                entry("location", location(row)), entry("before", row.getExistingSnippet()),
                entry("after", row.getSuggestedSnippet()), entry("risks", row.getRisksAndBreakingChanges()),
                entry("steps", new Markup(steps)), entry("source", row.getRelease().getSourceUrl()),
                entry("sourceLabel", advisory ? "View security advisory" : technology(row).length() > 20
                        ? "View official release" : "View " + technology(row) + " release")));
    }

    private static Markup evidence(String quote) {
        // Only link numeric GitHub references whose text and destination agree.
        String plain = escape(quote.replaceFirst("^“[-*] ", "“")).replace("\n", "<br>");
        String linked = GITHUB_ISSUE.matcher(plain).replaceAll(
                "<a class=\"link\" style=\"color:#5238bd;text-decoration:underline\" href=\"$2\">#$1</a>");
        return new Markup("<p class=\"muted\" style=\"margin:14px 0 0;color:#596279;font:14px/21px Arial,sans-serif;word-wrap:break-word\">"
                + "<strong>Release note</strong> &nbsp;" + linked + "</p>");
    }

    private static Markup location(Recommendation row) {
        var location = LOCATION.matcher(row.getCodeLocation());
        var project = row.getProject();
        String file = row.getFilePath();
        if (project == null || !location.matches() || file.startsWith("/") || Arrays.asList(file.split("/")).contains("..")) {
            return new Markup(escape(file + " · " + row.getCodeLocation()));
        }
        String commit = location.group(2);
        String url = "https://github.com/" + project.getGithubOwner() + "/" + project.getGithubRepo()
                + "/blob/" + commit + "/" + UriUtils.encodePath(file, UTF_8) + "#" + location.group(1);
        return new Markup("<a class=\"link\" href=\"" + escape(url) + "\" title=\"" + escape(row.getCodeLocation())
                + "\" style=\"color:#5238bd;text-decoration:underline\">" + escape(file) + " · " + location.group(1)
                + "</a> &nbsp;@ " + commit.substring(0, 7));
    }

    private static String template(String name) {
        try {
            return new ClassPathResource("mail/" + name + ".html").getContentAsString(UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    // Only fragments composed here contain trusted markup. Never expand tokens inside a value.
    private record Markup(String html) {}

    private static String fill(String template, Map<String, ?> fields) {
        return FIELD.matcher(template).replaceAll(match -> {
            Object value = Objects.requireNonNull(fields.get(match.group(1)), match.group(1));
            return Matcher.quoteReplacement(value instanceof Markup m ? m.html() : escape(value.toString()));
        });
    }

    private static String escape(String text) {
        return HtmlUtils.htmlEscape(text, "UTF-8");
    }
}
