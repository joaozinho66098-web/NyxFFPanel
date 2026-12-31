package com.nyx.ffpanel;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class MiniJson {

    private MiniJson() {}

    public static Object parse(String text) {
        Parser p = new Parser(text);
        Object value = p.value();
        p.skipWhitespace();
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asObject(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asArray(Object o) {
        return o instanceof List ? (List<Object>) o : new ArrayList<>();
    }

    public static String asString(Object o, String fallback) {
        return o == null ? fallback : String.valueOf(o);
    }

    private static final class Parser {
        private final String s;
        private int i = 0;

        Parser(String s) { this.s = s; }

        void skipWhitespace() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        Object value() {
            skipWhitespace();
            if (i >= s.length()) return null;
            char c = s.charAt(i);
            if (c == '{') return object();
            if (c == '[') return array();
            if (c == '"') return string();
            if (c == 't' && s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (c == 'f' && s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (c == 'n' && s.startsWith("null", i)) { i += 4; return null; }
            return number();
        }

        Map<String, Object> object() {
            Map<String, Object> map = new LinkedHashMap<>();
            i++; // '{'
            skipWhitespace();
            while (i < s.length() && s.charAt(i) != '}') {
                String key = string();
                skipWhitespace();
                if (i < s.length() && s.charAt(i) == ':') i++;
                map.put(key, value());
                skipWhitespace();
                if (i < s.length() && s.charAt(i) == ',') i++;
                skipWhitespace();
            }
            if (i < s.length()) i++; // '}'
            return map;
        }

        List<Object> array() {
            List<Object> list = new ArrayList<>();
            i++; // '['
            skipWhitespace();
            while (i < s.length() && s.charAt(i) != ']') {
                list.add(value());
                skipWhitespace();
                if (i < s.length() && s.charAt(i) == ',') i++;
                skipWhitespace();
            }
            if (i < s.length()) i++; // ']'
            return list;
        }

        String string() {
            skipWhitespace();
            if (i >= s.length() || s.charAt(i) != '"') return "";
            i++;
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') break;
                if (c == '\\' && i < s.length()) {
                    char esc = s.charAt(i++);
                    switch (esc) {
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        default: sb.append(esc); break;
                    }
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        }

        String number() {
            int start = i;
            while (i < s.length() &&
                    (Character.isDigit(s.charAt(i)) || s.charAt(i) == 'x' || s.charAt(i) == 'X' ||
                     s.charAt(i) == 'a' || s.charAt(i) == 'b' || s.charAt(i) == 'c' ||
                     s.charAt(i) == 'd' || s.charAt(i) == 'e' || s.charAt(i) == 'f' ||
                     s.charAt(i) == 'A' || s.charAt(i) == 'B' || s.charAt(i) == 'C' ||
                     s.charAt(i) == 'D' || s.charAt(i) == 'E' || s.charAt(i) == 'F')) {
                i++;
            }
            return s.substring(start, i);
        }
    }
}
