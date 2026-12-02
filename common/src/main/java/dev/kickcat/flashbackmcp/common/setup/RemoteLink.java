package dev.kickcat.flashbackmcp.common.setup;

import java.net.URI;
import java.util.Locale;

/**
 * One-paste connection strings for the remote relay: {@code fmcp://host:port#token} (HTTP) or
 * {@code fmcps://host[:port]#token} (HTTPS). Printed by {@code relay --print-connect-string}.
 */
public record RemoteLink(String relayUrl, String token) {

    public static RemoteLink parse(String text) {
        if (text == null) {
            throw new IllegalArgumentException("Empty connection string");
        }
        String s = text.trim();
        int hash = s.indexOf('#');
        if (hash < 0 || hash == s.length() - 1) {
            throw new IllegalArgumentException("Connection string has no token (expected fmcp://host:port#token)");
        }
        String token = s.substring(hash + 1).trim();
        String address = s.substring(0, hash);
        String lower = address.toLowerCase(Locale.ROOT);
        String scheme;
        if (lower.startsWith("fmcps://")) {
            scheme = "https";
            address = address.substring(8);
        } else if (lower.startsWith("fmcp://")) {
            scheme = "http";
            address = address.substring(7);
        } else if (lower.startsWith("http://") || lower.startsWith("https://")) {
            URI uri = URI.create(address);
            return new RemoteLink(uri.getScheme() + "://" + uri.getRawAuthority(), token);
        } else {
            throw new IllegalArgumentException("Connection string must start with fmcp:// or fmcps://");
        }
        while (address.endsWith("/")) {
            address = address.substring(0, address.length() - 1);
        }
        if (address.isEmpty() || address.contains("/") || address.contains(" ")) {
            throw new IllegalArgumentException("Bad host in connection string");
        }
        if (!token.matches("[A-Za-z0-9._~-]{8,}")) {
            throw new IllegalArgumentException("Token looks wrong (letters/digits, at least 8)");
        }
        return new RemoteLink(scheme + "://" + address, token);
    }

    public static String format(String relayUrl, String token) {
        URI uri = URI.create(relayUrl.trim());
        String scheme = "https".equalsIgnoreCase(uri.getScheme()) ? "fmcps" : "fmcp";
        return scheme + "://" + uri.getRawAuthority() + "#" + token;
    }
}
