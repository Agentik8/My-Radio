package com.agentik8.myradio;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

public final class UrlPolicy {
    private UrlPolicy() {}
    public static boolean isValidHttpUrl(String value, int maxLength) {
        if (value == null || value.isEmpty() || value.length() > maxLength) return false;
        for (int i=0;i<value.length();i++) {
            char ch=value.charAt(i);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch)) return false;
        }
        try {
            URI uri=new URI(value);
            String scheme=uri.getScheme(), host=uri.getHost();
            if (scheme==null || host==null || host.trim().isEmpty()) return false;
            scheme=scheme.toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) return false;
            int port=uri.getPort();
            return port==-1 || (port>0 && port<=65535);
        } catch (URISyntaxException | IllegalArgumentException ignored) { return false; }
    }
}
