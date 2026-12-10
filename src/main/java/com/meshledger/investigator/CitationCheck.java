package com.meshledger.investigator;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.LongPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Day 25's rule, as code: an investigator's report may cite only transactions that are real. Every id the report
 * cites ("tx 1042", "tx #1042", "transaction 1042", and chains like "tx 1042 → 1043 → 1044") must be in the ledger
 * (else it is <em>invented</em>), and must have come back from one of the tools during the investigation (else it is
 * <em>unseen</em>: a real id the model guessed, which is no better). A report passes only with neither.
 */
public final class CitationCheck {
    private CitationCheck() {}

    public record Result(Set<Long> cited, Set<Long> invented, Set<Long> unseen) {
        public boolean clean() {
            return invented.isEmpty() && unseen.isEmpty();
        }
    }

    private static final Pattern CITATION = Pattern.compile(
            "\\b(?:tx|transaction)\\s*#?\\s*(\\d+)((?:\\s*(?:→|->|,|and|&)\\s*(?:tx\\s*)?#?\\s*\\d+)*)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NUMBER = Pattern.compile("\\d+");

    /** The transaction ids a report cites. */
    public static Set<Long> cited(String report) {
        Set<Long> ids = new TreeSet<>();
        Matcher m = CITATION.matcher(report);
        while (m.find()) {
            ids.add(Long.parseLong(m.group(1)));
            Matcher more = NUMBER.matcher(m.group(2));
            while (more.find()) ids.add(Long.parseLong(more.group()));
        }
        return ids;
    }

    public static Result check(String report, Set<Long> seen, LongPredicate inLedger) {
        Set<Long> cited = cited(report), invented = new TreeSet<>(), unseen = new TreeSet<>();
        for (long id : cited) {
            if (!inLedger.test(id)) invented.add(id);
            else if (!seen.contains(id)) unseen.add(id);
        }
        return new Result(cited, invented, unseen);
    }

    /** Every transaction id in a tool's answer, however deep: what the investigator has actually been shown. */
    public static Set<Long> transactionIds(Object toolAnswer) {
        Set<Long> ids = new TreeSet<>();
        collect(toolAnswer, ids);
        return ids;
    }

    private static void collect(Object value, Set<Long> ids) {
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                String key = String.valueOf(e.getKey());
                if ((key.equals("transactionId") || key.equals("centerTransactionId")) && e.getValue() instanceof Number n) {
                    ids.add(n.longValue());
                } else {
                    collect(e.getValue(), ids);
                }
            }
        } else if (value instanceof Collection<?> list) {
            for (Object item : list) collect(item, ids);
        }
    }
}
