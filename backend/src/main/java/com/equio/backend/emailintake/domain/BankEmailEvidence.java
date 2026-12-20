package com.equio.backend.emailintake.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.DateTimeException;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class BankEmailEvidence {
    private static final String CODE = "S/\\.?|US\\$|R\\$|PEN|USD|EUR|MXN|COP|BRL|CLP|ARS|[$€]";
    private static final String NUMBER = "\\d{1,10}(?:[., \\u00a0]\\d{3}){0,3}(?:[.,]\\d{1,2})?";
    private static final Pattern MONEY = Pattern.compile("(?i)(?<![\\w.,+/-])(?:(" + CODE + ")\\s*(" + NUMBER
            + ")|(" + NUMBER + ")\\s*(" + CODE + "))(?![\\w/]|[.,]\\d|[ \\u00a0]\\d)");
    private static final Pattern DEBIT = Pattern.compile("\\b(?:total (?:debitado|cobrado|pagado)|cargo efectivo|monto debitado|amount charged|total paid)\\s*:?\\s*$");
    private static final Pattern OPERATION = Pattern.compile("\\b(?:monto (?:de (?:la )?(?:compra|operacion|transferencia)|original)|importe(?: original)?|total de (?:la )?compra|transaction amount)\\s*:?\\s*$");
    private static final Pattern AUXILIARY = Pattern.compile("\\b(?:saldo(?: disponible| anterior| actual)?|linea disponible|limite|subtotal|impuesto|igv|descuento|tipo de cambio|comision|iva|tax|balance)\\s*:?\\s*$");
    private static final Pattern RATE = Pattern.compile("(?im)^\\s*tipo de cambio\\s*:\\s*(?:s/\\s*)?(\\d{1,6}(?:[.,]\\d{1,8})?)\\s*$");
    private static final Pattern DATES = Pattern.compile("\\b(?:(\\d{4})-(\\d{2})-(\\d{2})|(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4})"
            + "|(\\d{1,2}) (?:de )?([a-z]+) (?:de )?(\\d{4})|([a-z]+) (\\d{1,2}), (\\d{4}))"
            + "(?:[t, \\t-]+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?:[ \\t]*(am|pm))?"
            + "(?:[ \\t]*(?:gmt|utc)?(z|[+-]\\d{1,2}(?::?\\d{2})?))?)?(?![\\w:])");
    private static final Map<String, Integer> MONTHS = Map.ofEntries(
            Map.entry("ene", 1), Map.entry("jan", 1), Map.entry("feb", 2), Map.entry("fev", 2),
            Map.entry("mar", 3), Map.entry("abr", 4), Map.entry("apr", 4), Map.entry("may", 5),
            Map.entry("mai", 5), Map.entry("jun", 6), Map.entry("jul", 7), Map.entry("ago", 8),
            Map.entry("aug", 8), Map.entry("sep", 9), Map.entry("set", 9), Map.entry("oct", 10),
            Map.entry("out", 10), Map.entry("nov", 11), Map.entry("dic", 12), Map.entry("dec", 12),
            Map.entry("dez", 12));
    // A colon, a Gmail bold value, or an adjacent table cell, never arbitrary prose.
    private static final Pattern MERCHANT = Pattern.compile(
            "(?im)^\\h*(?:comercio|establecimiento|merchant|nombre del comercio|empresa)"
            + "(?:\\h*:\\h*+(?:\\R)?|\\h+(?=\\*)| *\\t|\\h*\\R)\\h*+([^\\r\\n]{1,152})$");
    private static final Pattern OTHER_FIELD = Pattern.compile(
            "^(?:fecha|hora|importe|monto|total|tarjeta|numero|n[°º]|codigo|operacion|cuenta|saldo|moneda|destinatario|titular|tipo de)\\b");
    private static final Pattern PROTECTED_NAME = Pattern.compile("(?i)https?://|[@\\p{Cc}\\p{Cf}\\p{Cs}]|\\d{4,}|^\\s*(?:plin|yape)\\b");
    private static final Pattern NON_TRANSACTION_DATE = Pattern.compile("\\b(?:fecha (?:del correo|de (?:emision|recepcion|vencimiento))|sent|enviado|received|due date)\\s*:?\\s*$");
    private static final Pattern OPERATION_DATE = Pattern.compile("\\b(?:fecha (?:y hora )?(?:de (?:la )?)?(?:operacion|transaccion|compra|cargo)|transaction date)\\s*:?\\s*$");

    public record Money(BigDecimal amount, String currency) {}
    public record Evidence(Money debit, LocalDate day, LocalDateTime time, String merchant, Money original,
                           BigDecimal exchangeRate, String offset) {}
    private record DateValue(LocalDate day, LocalDateTime time, ZoneOffset offset) {}

    public Evidence extract(String text) {
        var primary = new LinkedHashSet<Money>();
        var debits = new LinkedHashSet<Money>();
        var operationAmounts = new LinkedHashSet<Money>();
        var unlabelled = new LinkedHashSet<Money>();
        var amounts = MONEY.matcher(text);
        while (amounts.find()) {
            String label = prefix(text, amounts.start());
            if (AUXILIARY.matcher(label).find()) continue;
            String literal = amounts.group(2) != null ? amounts.group(2) : amounts.group(3);
            String code = amounts.group(1) != null ? amounts.group(1) : amounts.group(4);
            var value = new Money(decimal(literal), currency(code));
            if (DEBIT.matcher(label).find()) debits.add(value);
            else if (OPERATION.matcher(label).find()) operationAmounts.add(value);
            else unlabelled.add(value);
            primary.add(value);
        }
        Money debit = valid(unique(debits.isEmpty() ? primary : debits));
        Money original = valid(unique(operationAmounts));
        BigDecimal rate = rate(text);
        // An unexplained amount alongside a debit may be a second transaction.
        if (debit != null && unlabelled.stream().anyMatch(value -> !value.equals(unique(debits)))) {
            if (!debits.isEmpty()) debit = null;
        }
        if (debit != null && !debits.isEmpty() && operationAmounts.stream().anyMatch(value -> !value.equals(unique(debits)))) {
            if (original == null || debit.currency().equals(original.currency()) || rate == null
                    || debit.amount().divide(rate, 2, RoundingMode.HALF_UP).compareTo(original.amount()) != 0) {
                debit = null;
            }
        }
        if (debit == null || original == null || debit.equals(original)) {
            original = null;
            rate = null;
        }
        var allDates = new LinkedHashSet<DateValue>();
        var operationDates = new LinkedHashSet<DateValue>();
        String normalized = normalize(text);
        var dates = DATES.matcher(normalized);
        boolean invalid = false;
        while (dates.find()) {
            String label = prefix(normalized, dates.start());
            if (NON_TRANSACTION_DATE.matcher(label).find()) continue;
            try {
                LocalDate day = parseDay(dates);
                if (day == null) continue;
                LocalDateTime time = parseTime(dates, day);
                ZoneOffset offset = dates.group(17) == null ? null : offset(dates.group(17));
                var value = new DateValue(day, time, offset);
                allDates.add(value);
                if (OPERATION_DATE.matcher(label).find()) operationDates.add(value);
            } catch (DateTimeException | NumberFormatException ex) {
                invalid = true;
            }
        }
        var date = invalid ? null : unique(operationDates.isEmpty() ? allDates : operationDates);
        // An unlabelled second timestamp is not safe to silently combine with the selected amount.
        if (allDates.size() > 1) date = null;
        var names = new LinkedHashSet<String>();
        var name = MERCHANT.matcher(text);
        while (name.find()) {
            String value = name.group(1).strip();
            if (value.startsWith("*") && value.endsWith("*") && value.length() > 1) {
                value = value.substring(1, value.length() - 1).strip();
            }
            if (value.length() <= 150 && value.codePoints().anyMatch(Character::isLetter)
                    && !value.startsWith("*") && !value.endsWith("*")
                    && !OTHER_FIELD.matcher(normalize(value)).find()
                    && !PROTECTED_NAME.matcher(value).find()) names.add(value);
        }
        return new Evidence(debit, date == null ? null : date.day(), date == null ? null : date.time(),
                unique(names), original, rate, date == null || date.offset() == null ? null : date.offset().getId());
    }

    private static LocalDate parseDay(java.util.regex.Matcher match) {
        if (match.group(1) != null) return LocalDate.of(number(match, 1), number(match, 2), number(match, 3));
        if (match.group(4) != null) return LocalDate.of(number(match, 6), number(match, 5), number(match, 4));
        boolean monthFirst = match.group(10) != null;
        String monthName = match.group(monthFirst ? 10 : 8);
        Integer month = monthName.length() < 3 ? null : MONTHS.get(monthName.substring(0, 3));
        if (month == null) return null;
        return LocalDate.of(number(match, monthFirst ? 12 : 9), month, number(match, monthFirst ? 11 : 7));
    }

    private static LocalDateTime parseTime(java.util.regex.Matcher match, LocalDate day) {
        if (match.group(13) == null) return null;
        int hours = number(match, 13);
        String meridiem = match.group(16);
        if (meridiem != null) {
            if (hours < 1 || hours > 12) throw new DateTimeException("Invalid 12-hour clock");
            hours = hours % 12 + ("pm".equals(meridiem) ? 12 : 0);
        }
        return LocalDateTime.of(day, LocalTime.of(hours, number(match, 14),
                match.group(15) == null ? 0 : number(match, 15)));
    }

    private static ZoneOffset offset(String value) {
        return ZoneOffset.of("z".equals(value) ? "Z"
                : value.length() == 2 ? value.charAt(0) + "0" + value.charAt(1) : value);
    }

    private static int number(java.util.regex.Matcher match, int index) {
        return Integer.parseInt(match.group(index));
    }

    private static String prefix(String text, int index) {
        int start = Math.max(Math.max(0, index - 100), text.lastIndexOf('\n', index - 1) + 1);
        if (text.substring(start, index).isBlank() && start > 0 && text.charAt(start - 1) == '\n') {
            start = Math.max(Math.max(0, index - 100), text.lastIndexOf('\n', start - 2) + 1);
        }
        return normalize(text.substring(start, index)).strip();
    }

    static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }

    private static String currency(String code) {
        return switch (code.toUpperCase(Locale.ROOT)) {
            case "S/", "S/." -> "PEN";
            case "US$" -> "USD";
            case "R$" -> "BRL";
            case "€" -> "EUR";
            case "$" -> null;
            default -> code.toUpperCase(Locale.ROOT);
        };
    }

    private static BigDecimal decimal(String value) {
        String text = value.replace('\u00a0', ' ');
        int separator = Math.max(text.lastIndexOf('.'), text.lastIndexOf(','));
        boolean fraction = separator >= 0 && text.length() - separator - 1 <= 2;
        String integer = fraction ? text.substring(0, separator) : text;
        if (!integer.matches("\\d{1,10}")) {
            if (!integer.matches("\\d{1,3}(?:\\.\\d{3})+|\\d{1,3}(?:,\\d{3})+|\\d{1,3}(?: \\d{3})+")) return null;
            if (fraction && integer.indexOf(text.charAt(separator)) >= 0) return null;
            integer = integer.replaceAll("[., ]", "");
        }
        return new BigDecimal(integer + (fraction ? "." + text.substring(separator + 1) : "")).setScale(2);
    }

    private static BigDecimal rate(String text) {
        var values = new LinkedHashSet<BigDecimal>();
        var matcher = RATE.matcher(normalize(text));
        while (matcher.find()) values.add(new BigDecimal(matcher.group(1).replace(',', '.')).stripTrailingZeros());
        var value = unique(values);
        return value != null && value.signum() > 0 ? value : null;
    }

    private static Money valid(Money value) {
        return value != null && value.currency() != null && value.amount() != null && value.amount().signum() > 0
                && value.amount().precision() <= 12 ? value : null;
    }

    private static <T> T unique(Set<T> values) {
        return values.size() == 1 ? values.iterator().next() : null;
    }
}
