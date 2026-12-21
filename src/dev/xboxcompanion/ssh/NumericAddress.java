package dev.xboxcompanion.ssh;

import java.net.URI;
import java.net.URISyntaxException;
import java.text.Normalizer;

final class NumericAddress {
    private NumericAddress() { }

    static String hostFrom(String input) {
        String address = Normalizer.normalize(input, Normalizer.Form.NFKC)
                .replaceAll("\\p{Cf}", "").replace('。', '.').trim();
        String ipv4 = parseIpv4(address);
        if (ipv4 != null) return ipv4;

        // Plain IPv6 has no URI brackets. The activity validates its numeric form.
        if (address.indexOf(':') != address.lastIndexOf(':')
                && address.indexOf('/') < 0 && !address.startsWith("[")) {
            return address;
        }

        try {
            // Allow a pasted Device Portal URL. Its port is separate from the SSH port.
            URI endpoint = new URI(address.contains("://") ? address : "//" + address);
            String host = endpoint.getHost();
            if (host == null) return null;
            if (host.startsWith("[") && host.endsWith("]")) {
                return host.substring(1, host.length() - 1);
            }
            return parseIpv4(host);
        } catch (URISyntaxException invalid) {
            return null;
        }
    }

    private static String parseIpv4(String address) {
        String[] parts = address.split("\\.", -1);
        if (parts.length != 4) return null;
        StringBuilder normalized = new StringBuilder(15);
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) return null;
            int value = 0;
            for (int index = 0; index < part.length(); index++) {
                int digit = Character.digit(part.charAt(index), 10);
                if (digit < 0) return null;
                value = value * 10 + digit;
            }
            if (value > 255) return null;
            if (normalized.length() > 0) normalized.append('.');
            normalized.append(value);
        }
        return normalized.toString();
    }
}
