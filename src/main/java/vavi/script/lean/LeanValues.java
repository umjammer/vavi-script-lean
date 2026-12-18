/*
 * Copyright (c) 2026 by Naohide Sano, All rights reserved.
 *
 * Programmed by Naohide Sano
 */

package vavi.script.lean;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


/**
 * Converts values between Java and Lean.
 *
 * @author <a href="mailto:umjammer@gmail.com">Naohide Sano</a> (nsano)
 * @version 0.00 2026-12-19 nsano initial version <br>
 */
final class LeanValues {

    private LeanValues() {}

    /**
     * @param type Lean type
     * @param term Lean term
     */
    record Typed(String type, String term) {}

    /** @return empty when the value has no Lean counterpart */
    static Optional<Typed> toLean(Object value) {
        return Optional.ofNullable(switch (value) {
            case Boolean b -> new Typed("Bool", b.toString());
            case Byte n -> integer(n.toString());
            case Short n -> integer(n.toString());
            case Integer n -> integer(n.toString());
            case Long n -> integer(n.toString());
            case BigInteger n -> integer(n.toString());
            case Float n -> floating(n.doubleValue());
            case Double n -> floating(n);
            case String s -> new Typed("String", quote(s));
            case Character c when !Character.isSurrogate(c) -> new Typed("Char", "(Char.ofNat " + (int) c + ")");
            case List<?> list -> list(list);
            case null, default -> null;
        });
    }

    private static Typed integer(String n) {
        return new Typed("Int", "(" + n + ")");
    }

    private static Typed floating(double n) {
        String term = Double.isNaN(n) ? "(0.0 / 0.0)" :
                      Double.isInfinite(n) ? (n > 0 ? "(1.0 / 0.0)" : "(-1.0 / 0.0)") :
                      "(" + n + ")";
        return new Typed("Float", term);
    }

    /** the element type must be known and unique */
    private static Typed list(List<?> list) {
        String type = null;
        List<String> terms = new ArrayList<>();
        for (Object element : list) {
            Typed typed = toLean(element).orElse(null);
            if (typed == null || type != null && !type.equals(typed.type)) {
                return null;
            }
            type = typed.type;
            terms.add(typed.term);
        }
        return type == null ? null : new Typed("(List " + type + ")", "[" + String.join(", ", terms) + "]");
    }

    /** @return a Lean string literal in a single line */
    static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20 || c == 0x7f) {
                        sb.append("\\x%02x".formatted((int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }

    /**
     * @param text a result of {@code #eval}
     * @return Boolean, Integer, Long, BigInteger, Double, String, Character, List of them,
     *         null for the unit, or the text as is when it's something else
     */
    static Object toJava(String text) {
        String trimmed = text.strip();
        if (trimmed.equals("()")) {
            return null;
        }
        Parser parser = new Parser(trimmed);
        try {
            Object value = parser.value();
            return parser.pos == trimmed.length() ? value : text;
        } catch (IllegalArgumentException e) {
            return text;
        }
    }

    /** A parser for the output of Lean's {@code Repr}. Throws IllegalArgumentException for unknown forms. */
    private static class Parser {

        private static final Pattern atom = Pattern.compile("(?<int>-?\\d+)(?<frac>\\.\\d+)?|[\\w-]+");

        private final String s;
        private int pos;

        Parser(String s) {
            this.s = s;
        }

        Object value() {
            if (s.startsWith("#[", pos)) {
                pos += 2;
                return list();
            } else if (s.startsWith("[", pos)) {
                pos++;
                return list();
            } else if (s.startsWith("\"", pos)) {
                pos++;
                return quoted('"');
            } else if (s.startsWith("'", pos)) {
                pos++;
                String c = quoted('\'');
                // a supplementary character doesn't fit in java's char
                return c.length() == 1 ? (Object) c.charAt(0) : c;
            }
            return atom();
        }

        private Object atom() {
            Matcher m = atom.matcher(s).region(pos, s.length());
            if (!m.lookingAt()) {
                throw new IllegalArgumentException(s);
            }
            pos = m.end();
            if (m.group("frac") != null) {
                return Double.valueOf(m.group());
            } else if (m.group("int") != null) {
                BigInteger n = new BigInteger(m.group());
                return n.bitLength() < 32 ? (Object) n.intValue() : n.bitLength() < 64 ? (Object) n.longValue() : n;
            }
            return switch (m.group()) {
                case "true" -> true;
                case "false" -> false;
                case "inf" -> Double.POSITIVE_INFINITY;
                case "-inf" -> Double.NEGATIVE_INFINITY;
                case "NaN" -> Double.NaN;
                default -> throw new IllegalArgumentException(s);
            };
        }

        private List<Object> list() {
            List<Object> list = new ArrayList<>();
            space();
            if (accept(']')) {
                return list;
            }
            while (true) {
                space();
                list.add(value());
                space();
                if (accept(']')) {
                    return list;
                } else if (!accept(',')) {
                    throw new IllegalArgumentException(s);
                }
            }
        }

        private String quoted(char end) {
            StringBuilder sb = new StringBuilder();
            while (!accept(end)) {
                char c = next();
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                c = next();
                switch (c) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case 'x' -> sb.append(hex(2));
                    case 'u' -> sb.append(hex(4));
                    default -> sb.append(c);
                }
            }
            return sb.toString();
        }

        private char hex(int digits) {
            if (pos + digits > s.length()) {
                throw new IllegalArgumentException(s);
            }
            pos += digits;
            return (char) Integer.parseInt(s.substring(pos - digits, pos), 16);
        }

        private char next() {
            if (pos >= s.length()) {
                throw new IllegalArgumentException(s);
            }
            return s.charAt(pos++);
        }

        private boolean accept(char c) {
            if (pos < s.length() && s.charAt(pos) == c) {
                pos++;
                return true;
            }
            return false;
        }

        private void space() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }
    }
}
