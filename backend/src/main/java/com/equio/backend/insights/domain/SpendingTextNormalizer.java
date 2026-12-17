package com.equio.backend.insights.domain;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure, deterministic Stage 2 text normalizer.
 * Preserves original descriptions for presentation and derives safe canonical keys without
 * destroying meaningful quantities (e.g. "7 Eleven", "3B", "250 g", "2x1").
 */
public final class SpendingTextNormalizer {
    public static final String NORMALIZER_VERSION = "v1";

    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Cs}]+");
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern TICKET_REFERENCE = Pattern.compile(
            "(?i)(?:\\b(?:ticket|ref|referencia|op|operacion|operación|nro|num|numero|número|boleta|factura|voucher|transaccion|transacción)\\s*(?:n\\.?|nro\\.?|#|:)?\\s*[0-9]{2,}(?:-[0-9]+)?\\b|#\\s*[0-9]{2,}(?:-[0-9]+)?)");
    private static final Pattern NON_ALNUM_KEEP_MEANINGFUL = Pattern.compile("[^\\p{L}\\p{N}\\s]+");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern HAS_TWO_ALNUM = Pattern.compile(".*[\\p{L}\\p{N}].*[\\p{L}\\p{N}].*");
    private static final Pattern PACKAGED_GOODS = Pattern.compile(
            "(?i)(?:\\b\\d+(?:[.,]\\d+)?\\s*(?:g|gr|gramos|kg|kilo|kilos|ml|l|lt|litro|litros|oz|lb|unid|unidades|pack)\\b"
                    + "|\\b(?:molido|en\\s+grano|bolsa|caja|sixpack|docena|fardo|saco|frasco|pote|botellon|bidon)\\b)");
    private static final Pattern WORD_PAQUETE = Pattern.compile("(?i)\\bpaquete\\b");
    private static final Pattern NON_GROCERY_PACKAGE_CONTEXT = Pattern.compile(
            "(?i)\\b(?:envio|envios|enviar|encomienda|encomiendas|courier|correo|postal|despacho|recojo|entrega"
                    + "|megas|mb|gb|gigas|datos|internet|saldo|minutos|sms|llamadas|recarga|plan|prepago|postpago|chip|roaming"
                    + "|turistico|turismo|viaje|viajes|tv|cable|streaming)\\b");
    private static final Pattern DELIVERY_SERVICE = Pattern.compile(
            "(?i)\\b(?:uber\\s+eats|didi\\s+food|rappi|pedidos\\s*ya|glovo|cornershop)\\b");

    private static final Set<String> PAYMENT_ONLY_NOTES = Set.of(
            "yape", "plin", "tarjeta", "efectivo", "transferencia", "pos",
            "cash", "card", "debito", "credito", "visa", "mastercard", "amex",
            "izipay", "niubiz", "culqi", "mercadopago", "mercado pago", "paypal",
            "bcp", "bbva", "interbank", "scotiabank", "pago", "compra", "consumo", "gasto", "transfer",
            "pago qr", "varios", "cositas", "no me acuerdo", "misc", "miscellaneous"
    );

    private static final Set<String> GENERIC_MERCHANTS = Set.of(
            "tambo", "oxxo", "listo", "mass", "metro", "wong", "plaza vea", "plazavea",
            "tottus", "vivanda", "makro", "rappi", "pedidosya", "pedidos ya",
            "uber", "uber eats", "didi", "didi food", "cabify", "indrive",
            "farmacia", "inkafarma", "mifarma", "amazon", "mercadolibre", "mercado libre",
            "bodega", "minimarket", "supermercado", "tienda", "kiosko", "kiosco"
    );

    private static final Set<String> ACCENT_SENSITIVE_WORDS = Set.of(
            "papa", "esta", "mas", "si", "te", "se", "el", "tu", "mi", "solo", "como", "que",
            "de", "ano", "peso", "canto", "paso", "pago", "casa", "copa"
    );

    public NormalizedNote normalize(String rawDescription) {
        if (rawDescription == null) {
            return NormalizedNote.empty("");
        }
        String sanitizedDisplay = MULTI_SPACE.matcher(CONTROL_CHARS.matcher(rawDescription).replaceAll(" ")).replaceAll(" ").trim();
        if (sanitizedDisplay.isEmpty()) {
            return NormalizedNote.empty("");
        }

        String lower = Normalizer.normalize(sanitizedDisplay, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        String withoutTickets = TICKET_REFERENCE.matcher(lower).replaceAll(" ");
        String cleaned = MULTI_SPACE.matcher(NON_ALNUM_KEEP_MEANINGFUL.matcher(withoutTickets).replaceAll(" ")).replaceAll(" ").trim();
        String asciiFolded = foldDiacritics(cleaned);

        boolean useful = !cleaned.isEmpty()
                && HAS_TWO_ALNUM.matcher(cleaned).matches()
                && !PAYMENT_ONLY_NOTES.contains(asciiFolded);
        boolean genericMerchant = useful && GENERIC_MERCHANTS.contains(asciiFolded);
        boolean packaged = useful && isPackagedGoods(asciiFolded);
        boolean delivery = useful && DELIVERY_SERVICE.matcher(asciiFolded).find();

        return new NormalizedNote(
                rawDescription,
                useful ? cleaned : "",
                useful ? asciiFolded : "",
                sanitizedDisplay,
                useful,
                genericMerchant,
                packaged,
                delivery
        );
    }

    /**
     * Exact canonical match or unambiguous diacritic-only match (ignoring accent-sensitive short homographs).
     */
    public boolean areEquivalentsByExactRule(NormalizedNote a, NormalizedNote b) {
        if (a == null || b == null || !a.usefulNote() || !b.usefulNote()) {
            return false;
        }
        if (a.exactKey().equals(b.exactKey())) {
            return true;
        }
        if (!a.asciiFolded().equals(b.asciiFolded())) {
            return false;
        }
        if (a.asciiFolded().length() < 4 || ACCENT_SENSITIVE_WORDS.contains(a.asciiFolded())) {
            return false;
        }
        return true;
    }

    private static boolean isPackagedGoods(String asciiFolded) {
        if (PACKAGED_GOODS.matcher(asciiFolded).find()) {
            return true;
        }
        return WORD_PAQUETE.matcher(asciiFolded).find()
                && !NON_GROCERY_PACKAGE_CONTEXT.matcher(asciiFolded).find();
    }

    public static String foldDiacritics(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String decomposed = Normalizer.normalize(input, Normalizer.Form.NFD);
        return COMBINING_MARKS.matcher(decomposed).replaceAll("");
    }

    static String wordingToken(String token) {
        String folded = foldDiacritics(token);
        return folded.length() < 4 || ACCENT_SENSITIVE_WORDS.contains(folded) ? token : folded;
    }

    static boolean isAccentSensitive(String token) {
        return ACCENT_SENSITIVE_WORDS.contains(foldDiacritics(token));
    }

    public record NormalizedNote(
            String raw,
            String exactKey,
            String asciiFolded,
            String displaySample,
            boolean usefulNote,
            boolean genericMerchant,
            boolean packagedGoods,
            boolean deliveryService
    ) {
        static NormalizedNote empty(String raw) {
            return new NormalizedNote(raw == null ? "" : raw, "", "", "", false, false, false, false);
        }

        /**
         * Canonical key used for exact grouping before semantic resolution.
         * Uses asciiFolded only for unambiguous terms (len >= 4 and not in accent-sensitive list)
         * so "café" and "cafe" share exact baseline identity while "papá" and "papa" remain distinct.
         */
        public String baselineKey() {
            if (!usefulNote) {
                return "";
            }
            if (asciiFolded.length() >= 4 && !ACCENT_SENSITIVE_WORDS.contains(asciiFolded)) {
                return asciiFolded;
            }
            return exactKey;
        }
    }
}
