package tv.biliclassic.util;

import java.net.URL;
import java.util.Locale;

/** Bilibili CDN format variants, without changing the crop, dimensions, or query. */
final class ImageRequestFormat {
    private ImageRequestFormat() {}

    static String webp(String address) {
        return variant(address, true);
    }

    static String originalOrJpeg(String address) {
        return variant(address, false);
    }

    private static String variant(String address, boolean webp) {
        try {
            URL url = new URL(address);
            if (!("http".equals(url.getProtocol()) || "https".equals(url.getProtocol()))) return address;
            String host = url.getHost().toLowerCase(Locale.US);
            if (!host.equals("hdslb.com") && !host.endsWith(".hdslb.com")) return address;

            int end = address.length();
            int query = address.indexOf('?');
            int fragment = address.indexOf('#');
            if (query >= 0) end = Math.min(end, query);
            if (fragment >= 0) end = Math.min(end, fragment);
            String path = url.getPath();
            int transform = path.lastIndexOf('@');
            String source = (transform < 0 ? path : path.substring(0, transform)).toLowerCase(Locale.US);
            boolean sourceWebp = source.endsWith(".webp");
            if (!(sourceWebp || source.endsWith(".jpg") || source.endsWith(".jpeg") || source.endsWith(".png"))) {
                return address;
            }
            String lower = path.toLowerCase(Locale.US);
            if (!webp && !lower.endsWith(".webp")) return address;
            if (webp && lower.endsWith(".webp")) return address;

            String extension = webp ? ".webp" : source.endsWith(".png") ? ".png" : ".jpg";
            String tail = address.substring(end);
            if (transform < 0) return address.substring(0, end) + "@" + extension + tail;
            int dot = path.lastIndexOf('.');
            if (dot > transform) {
                String output = lower.substring(dot);
                if (!(output.equals(".jpg") || output.equals(".jpeg") || output.equals(".png")
                        || output.equals(".webp"))) return address;
                end -= path.length() - dot;
            }
            return address.substring(0, end) + extension + tail;
        } catch (Exception e) {
            return address;
        }
    }
}
