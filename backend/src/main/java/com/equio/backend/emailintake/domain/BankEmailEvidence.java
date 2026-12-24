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
    private static final Pattern RECEIPT = Pattern.compile("\\b(?:recibo|receipt|fecha del pedido|order date)\\b");
    private static final Pattern BANK = Pattern.compile("\\b(?:consumo con|consumo tarjeta|tarjeta de (?:debito|credito)|card ending|card transaction|debitado de tu cuenta)\\b");
    private static final Pattern SERVICE_PAYMENT = Pattern.compile(
            "\\b(?:constancia|comprobante|confirmacion) de pago de (?:un )?servicios?\\b|\\bbill payment confirmation\\b");
    private static final Pattern BANK_CONTEXT = Pattern.compile(
            "\\b(?:banca (?:movil|por internet|digital)|cuenta (?:de origen|cargo|de cargo)|debito en cuenta|mobile banking|debited from)\\b");
    private static final Pattern BILL = Pattern.compile("\\b(?:factura|recibo|invoice|bill)\\b");
    private static final Pattern UNPAID = Pattern.compile(
            "\\b(?:(?:factura|recibo|pago) (?:esta )?(?:pendiente|por pagar|vencid[ao])|sin pagar|pendiente de pago"
            + "|unpaid|past due|payment (?:pending|overdue)|payment reminder|recordatorio de pago)\\b");
    private static final Pattern DUE = Pattern.compile(
            "\\b(?:vencimiento|vence|paga hasta|(?:importe|monto|total|saldo) a pagar|due date|amount due|payment due|pay by)\\b");
    private static final Pattern SETTLED = Pattern.compile(
            "\\b(?:pago (?:realizado|exitoso|confirmado|recibido)|total (?:pagado|debitado)|(?:factura|recibo) pagad[ao]"
            + "|amount paid|paid on|payment (?:received|completed)|total paid)\\b");

    public static boolean bankServicePayment(String normalized) {
        return SERVICE_PAYMENT.matcher(normalized).find() && BANK_CONTEXT.matcher(normalized).find();
    }

    public static boolean pendingBill(String normalized) {
        if (!BILL.matcher(normalized).find()) return false;
        return UNPAID.matcher(normalized).find() || (DUE.matcher(normalized).find()
                && !bankServicePayment(normalized) && !SETTLED.matcher(normalized).find());
    }

    private static final Pattern SELLER = Pattern.compile(
            "(?imu)^\\h*(?:your receipt from|receipt from|(?:seu |tu )?recibo de|seller:|vendedor:)\\h+"
            + "([\\p{L}][\\p{L}\\p{N} &'’.,-]{1,70}?)(?=\\h+(?:(?:US|R)?\\$|S/|EUR\\b|USD\\b|PEN\\b|#|n[º°])|\\h*$)");
    private static final Pattern STORE = Pattern.compile("(?imu)^\\h*(?:compraste|adquiriste|se renovó tu suscripción|se renovo tu suscripcion)"
            + " [^\\r\\n.]{1,90}? en ([\\p{L}][\\p{L}\\p{N} &'-]{1,50}?)(?=\\.| y se |$)");

    public static ExpenseDraft.EvidenceKind kind(String normalized, String subject) {
        if (bankServicePayment(normalized)) return ExpenseDraft.EvidenceKind.BANK;
        if (RECEIPT.matcher(normalize(subject)).find()) return ExpenseDraft.EvidenceKind.RECEIPT;
        if (BANK.matcher(normalized).find()) return ExpenseDraft.EvidenceKind.BANK;
        return RECEIPT.matcher(normalized).find() || (BILL.matcher(normalized).find() && SETTLED.matcher(normalized).find())
                ? ExpenseDraft.EvidenceKind.RECEIPT : null;
    }

    public static String receiptMerchant(String text) {
        String header = text.substring(0, Math.min(text.length(), 1000));
        var names = new LinkedHashSet<String>();
        for (var pattern : new Pattern[]{SELLER, STORE}) {
            var matcher = pattern.matcher(header);
            while (matcher.find()) {
                String name = matcher.group(1).strip();
                if (matcher.end() == header.length() && header.length() < text.length()) continue;
                if (PROTECTED_NAME.matcher(name).find() || OTHER_FIELD.matcher(normalize(name)).find()
                        || normalize(name).matches(".*\\b(?:pedido|pago|payment|order|compra|suscripcion|tu|su|your)\\b.*")) continue;
                if (pattern == STORE && !header.lines().anyMatch(line -> line.strip().equalsIgnoreCase(name))) continue;
                names.add(name);
            }
        }
        return unique(names);
    }
    private static final String CODE = "S/\\.?|US\\$|R\\$|PEN|USD|EUR|MXN|COP|BRL|CLP|ARS|[$€]";
    private static final String NUMBER = "\\d{1,10}(?:[., \\u00a0]\\d{3}){0,3}(?:[.,]\\d{1,2})?";
    private static final Pattern MONEY = Pattern.compile("(?i)(?<![\\w.,+/-])(?:(" + CODE + ")\\s*(" + NUMBER
            + ")|(" + NUMBER + ")\\s*(" + CODE + "))(?![\\w/]|[.,]\\d|[ \\u00a0]\\d)");
    private static final Pattern DEBIT = label("total (?:debitado|cobrado(?: al tipo de cambio)?|pagado|pago)"
            + "|cargo efectivo|monto debitado|amount (?:charged|paid)|total paid");
    private static final Pattern OPERATION = label("monto (?:de (?:la )?(?:compra|operacion|transferencia)|original|transferido)"
            + "|importe(?: original)?|total (?:del consumo|de (?:la )?compra)|transaction amount|transferencia de");
    private static final Pattern AUXILIARY = label("saldo(?: disponible| anterior| actual)?|linea disponible|limite|subtotal"
            + "|(?:impuestos?|igv|iva|vat|tax)(?: incluido| included)?(?: de| of)?|descuento|tipo de cambio|comision|balance"
            + "|exchange rate|amount due|total a pagar|proximo (?:pago|cobro|cargo)|next (?:payment|charge)");
    private static final Pattern FUTURE = Pattern.compile("\\b(?:se renovara|renovara automaticamente|cambiara automaticamente"
            + "|se cobrara|se te cobrara|will (?:renew|be charged)|renews? (?:on|at)|next billing)"
            + "\\b[^.!?;:\\n]{0,105}:?\\s*$");
    private static final Pattern RATE = Pattern.compile("(?<!\\bal )\\b(?:tipo de cambio|exchange rate)\\s*:?\\s*(?:s/\\s*)?"
            + "(\\d{1,6}(?:[.,]\\d{1,8})?)(?![\\w.,])");
    private static final Pattern SOFT_WRAP = Pattern.compile("(?<!\\n)\\n(?!\\n)");
    private static final String DAY = "\\b(?:(\\d{4})-(\\d{2})-(\\d{2})|(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4})"
            + "|(\\d{1,2}) (?:de )?([a-z]+) (?:de )?(\\d{4})|([a-z]+) (\\d{1,2}), (\\d{4}))";
    private static final Pattern BILLING_RANGE = Pattern.compile("(?m)^ *" + DAY + " *(?:[-\\u2013\\u2014]| to | al ) *" + DAY + " *$");
    private static final Pattern DATES = Pattern.compile(DAY
            + "(?:[t, \\t-]+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?:\\h*([ap])\\.?\\h*m\\b\\.?)?"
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
    private static final Pattern PROTECTED_NAME = Pattern.compile("(?i)https?://|[@\\p{Cc}\\p{Cf}\\p{Cs}]|\\d{4,}"
            + "|(?:\\d[ .-]?){7}|\\b(?:plin|yape|destinatario|beneficiario|titular|cuenta|tarjeta)\\b");
    private static final Pattern TERMINAL_PREFIX = Pattern.compile("^\\d{4,8}\\h+(?=\\p{L})");
    private static final Pattern REFERENCE_SUFFIX = Pattern.compile("\\h*(?:\\*|#|\\b(?:ref\\.?|terminal|pos)\\h*:?\\h*)\\d{4,16}$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NON_TRANSACTION_DATE = label("fecha del correo|(?:fecha de )?(?:emision|recepcion|vencimiento"
            + "|renovacion|entrega|envio)|sent|enviado|received|due date|(?:renewal|delivery|expiration|invoice) date"
            + "|proximo (?:cobro|pago|cargo)|next (?:payment|charge)");
    private static final Pattern OPERATION_DATE = label("fecha y hora|fecha (?:y hora )?(?:de (?:la )?|del )?"
            + "(?:operacion|transaccion|compra|cargo|pedido|pago)|(?:transaction|order|purchase|payment) date|paid on");

    private static Pattern label(String alternatives) {
        return Pattern.compile("\\b(?:" + alternatives + ")\\s*:?\\s*$");
    }

    public record Money(BigDecimal amount, String currency) {}
    public record Evidence(Money debit, LocalDate day, LocalDateTime time, String merchant, Money original,
                           BigDecimal exchangeRate, String offset, BigDecimal dollarAmountHint) {}
    private record DateValue(LocalDate day, LocalDateTime time, ZoneOffset offset) {}

    public Evidence extract(String text) {
        return extract(text, false);
    }

    public Evidence extract(String text, boolean receipt) {
        // Preserve field boundaries for names. Fold soft wraps and emphasis only for numeric evidence.
        String fields = normalize(text).replace('*', ' ').replaceAll("\\h+", " ").replaceAll(" *\\R *", "\n");
        var money = extractAmounts(fields, receipt);
        // Only standalone periods, never two separately labelled payment dates.
        if (receipt) fields = BILLING_RANGE.matcher(fields).replaceAll("");
        var date = extractDate(SOFT_WRAP.matcher(fields).replaceAll(" "));
        return new Evidence(money.debit(), date == null ? null : date.day(), date == null ? null : date.time(),
                extractMerchant(text), money.original(), money.rate(),
                date == null || date.offset() == null ? null : date.offset().getId(), money.dollarAmountHint());
    }

    private record Amounts(Money debit, Money original, BigDecimal rate, BigDecimal dollarAmountHint) {
        private Amounts(Money debit, Money original, BigDecimal rate) {
            this(debit, original, rate, null);
        }
    }

    private static final Pattern RECEIPT_TOTAL = Pattern.compile("(?:^|\\n)total *:? *$");
    private static final Pattern PAYMENT_TOTAL = label("monto total|importe total|total amount");
    private static final Pattern COMPONENT = label("cargo fijo|mora|interes(?:es)? (?:por|de) mora|late fee|fixed fee");
    private static final Pattern NET = label("subtotal|total excluding tax|total sin impuestos");
    private static final Pattern TAX = label("(?:vat|tax|igv|iva|impuesto)(?: - [a-z ]{1,32})?(?: \\(\\d{1,2}(?:[.,]\\d+)?%\\))?");

    private static Amounts extractAmounts(String text, boolean receipt) {
        var primary = new LinkedHashSet<Money>();
        var debits = new LinkedHashSet<Money>();
        var operationAmounts = new LinkedHashSet<Money>();
        var unlabelled = new LinkedHashSet<Money>();
        var totals = new LinkedHashSet<Money>();
        var net = new LinkedHashSet<Money>();
        var taxes = new LinkedHashSet<Money>();
        var paymentTotals = new LinkedHashSet<Money>();
        var components = new java.util.ArrayList<Money>();
        var amounts = MONEY.matcher(text);
        while (amounts.find()) {
            String field = prefix(text, amounts.start());
            String label = SOFT_WRAP.matcher(field).replaceAll(" ");
            boolean charged = DEBIT.matcher(label).find();
            String literal = amounts.group(2) != null ? amounts.group(2) : amounts.group(3);
            String code = amounts.group(1) != null ? amounts.group(1) : amounts.group(4);
            var value = new Money(decimal(literal), currency(code));
            if (!receipt && PAYMENT_TOTAL.matcher(label).find()) paymentTotals.add(value);
            if (!receipt && COMPONENT.matcher(label).find()) {
                components.add(value);
                continue;
            }
            if (receipt) {
                if (RECEIPT_TOTAL.matcher(field).find()) totals.add(value);
                if (NET.matcher(label).find()) net.add(value);
                else if (TAX.matcher(label).find()) taxes.add(value);
            }
            if (!charged && (AUXILIARY.matcher(label).find() || FUTURE.matcher(label).find())) continue;
            if (charged) debits.add(value);
            else if (OPERATION.matcher(label).find()) operationAmounts.add(value);
            else unlabelled.add(value);
            primary.add(value);
        }
        // A fee is not a separate payment. Require the same currency and an exact breakdown.
        if (!components.isEmpty()) {
            Money total = valid(unique(paymentTotals));
            Money base = valid(unique(operationAmounts));
            if (total == null || base == null || !total.currency().equals(base.currency())
                    || components.stream().anyMatch(c -> c.amount() == null || !total.currency().equals(c.currency()))
                    || components.stream().map(Money::amount).reduce(base.amount(), BigDecimal::add)
                            .compareTo(total.amount()) != 0
                    || primary.stream().anyMatch(v -> !v.equals(base) && !v.equals(total))
                    || debits.stream().anyMatch(v -> !v.equals(total))) return new Amounts(null, null, null);
            return new Amounts(total, null, null);
        }
        Money debit = valid(unique(debits.isEmpty() ? primary : debits));
        if (receipt && debit == null) {
            Money paid = unique(debits);
            if (paid == null || paid.currency() != null || !validAmount(paid.amount())
                    || !operationAmounts.isEmpty() || (!totals.isEmpty() && !paid.equals(unique(totals)))) {
                return new Amounts(null, null, null);
            }
            // Extra prices are only explained when net + tax reconciles to both total and paid.
            primary.remove(paid);
            if (!primary.isEmpty() || !net.isEmpty() || !taxes.isEmpty()) {
                Money base = unique(net);
                Money tax = unique(taxes);
                if (totals.isEmpty() || base == null || tax == null || base.currency() != null || tax.currency() != null
                        || !validAmount(base.amount()) || !validAmount(tax.amount())
                        || base.amount().add(tax.amount()).compareTo(paid.amount()) != 0
                        || !primary.stream().allMatch(v -> v.equals(base) || v.equals(tax))) {
                    return new Amounts(null, null, null);
                }
            }
            return new Amounts(null, null, null, paid.amount());
        }
        Money original = unique(operationAmounts);
        Money onlyAmount = unique(primary);
        if (onlyAmount != null && onlyAmount.currency() == null && validAmount(onlyAmount.amount())
                && (!debits.isEmpty() || !operationAmounts.isEmpty())) {
            return new Amounts(null, null, null, onlyAmount.amount());
        }
        BigDecimal rate = rate(text);
        // An unexplained amount alongside a debit may be a second transaction.
        if (debit == null || debits.isEmpty()) return new Amounts(debit, null, null);
        for (Money value : unlabelled) {
            if (!value.equals(debit) && !value.equals(original)) return new Amounts(null, null, null);
        }
        if (operationAmounts.isEmpty() || debit.equals(original)) return new Amounts(debit, null, null);
        if (original == null || original.amount() == null || original.amount().signum() <= 0
                || debit.currency().equals(original.currency()) || rate == null
                || debit.amount().divide(rate, 2, RoundingMode.HALF_UP).compareTo(original.amount()) != 0) {
            return new Amounts(null, null, null);
        }
        // An ambiguous symbol may corroborate the conversion but never establishes a currency.
        return valid(original) == null ? new Amounts(debit, null, null) : new Amounts(debit, original, rate);
    }

    private static DateValue extractDate(String normalized) {
        var allDates = new LinkedHashSet<DateValue>();
        var dates = DATES.matcher(normalized);
        while (dates.find()) {
            String label = prefix(normalized, dates.start());
            if (NON_TRANSACTION_DATE.matcher(label).find()) continue;
            if (!OPERATION_DATE.matcher(label).find() && FUTURE.matcher(label).find()) continue;
            try {
                LocalDate day = parseDay(dates);
                if (day == null) continue;
                LocalDateTime time = parseTime(dates, day);
                ZoneOffset offset = dates.group(17) == null ? null : offset(dates.group(17));
                var value = new DateValue(day, time, offset);
                allDates.add(value);
            } catch (DateTimeException | NumberFormatException ex) {
                return null;
            }
        }
        // Do not silently attach an unrelated, unexplained second timestamp to the debit.
        return unique(allDates);
    }

    private static String extractMerchant(String text) {
        var names = new LinkedHashSet<String>();
        var name = MERCHANT.matcher(text);
        while (name.find()) {
            String value = name.group(1).strip();
            if (value.startsWith("*") && value.endsWith("*") && value.length() > 1) {
                value = value.substring(1, value.length() - 1).strip();
            }
            value = TERMINAL_PREFIX.matcher(value).replaceFirst("");
            value = REFERENCE_SUFFIX.matcher(value).replaceFirst("").strip();
            if (value.length() <= 150 && value.codePoints().anyMatch(Character::isLetter)
                    && !value.startsWith("*") && !value.endsWith("*")
                    && !OTHER_FIELD.matcher(normalize(value)).find()
                    && !PROTECTED_NAME.matcher(value).find()) names.add(value);
        }
        return unique(names);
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
            hours = hours % 12 + ("p".equals(meridiem) ? 12 : 0);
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
        return text.substring(Math.max(0, index - 140), index).strip();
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
        var matcher = RATE.matcher(text);
        while (matcher.find()) values.add(new BigDecimal(matcher.group(1).replace(',', '.')).stripTrailingZeros());
        var value = unique(values);
        return value != null && value.signum() > 0 ? value : null;
    }

    private static Money valid(Money value) {
        return value != null && value.currency() != null && validAmount(value.amount()) ? value : null;
    }

    private static boolean validAmount(BigDecimal value) {
        return value != null && value.signum() > 0 && value.precision() <= 12;
    }

    private static <T> T unique(Set<T> values) {
        return values.size() == 1 ? values.iterator().next() : null;
    }
}
