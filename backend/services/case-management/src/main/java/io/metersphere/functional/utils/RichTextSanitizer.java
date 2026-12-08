package io.metersphere.functional.utils;

import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;

import java.util.Locale;
import java.util.Set;

/**
 * Sanitizes user-authored rich text before it crosses a browser trust boundary.
 */
public final class RichTextSanitizer {

    private static final Set<String> LINK_SCHEMES = Set.of("http", "https", "mailto", "tel");
    private static final Set<String> IMAGE_SCHEMES = Set.of("http", "https");
    private static final Safelist RICH_TEXT_SAFELIST = new Safelist()
            .addTags(
                    "a", "b", "blockquote", "br", "caption", "code", "col", "colgroup", "del", "div", "em",
                    "figcaption", "figure", "h1", "h2", "h3", "h4", "h5", "h6", "hr", "i", "img", "input",
                    "label", "li", "mark", "ol", "p", "pre", "s", "span", "strong", "sub", "sup", "table",
                    "tbody", "td", "tfoot", "th", "thead", "tr", "u", "ul")
            .addAttributes(":all", "class")
            .addAttributes("a", "href", "title", "target", "rel")
            .addAttributes("img", "src", "alt", "title", "width", "height", "loading", "fileid", "permalinksrc", "psrc")
            .addAttributes("ol", "start", "type")
            .addAttributes("li", "value", "data-type", "data-checked")
            .addAttributes("ul", "data-type")
            .addAttributes("span", "data-type", "data-id")
            .addAttributes("input", "type", "checked", "disabled")
            .addAttributes("col", "span", "width")
            .addAttributes("colgroup", "span", "width")
            .addAttributes("table", "width")
            .addAttributes("td", "colspan", "rowspan", "width", "colwidth")
            .addAttributes("th", "colspan", "rowspan", "scope", "width", "colwidth");
    private static final Cleaner CLEANER = new Cleaner(RICH_TEXT_SAFELIST);

    private RichTextSanitizer() {
    }

    public static String sanitize(String richText) {
        if (StringUtils.isEmpty(richText)) {
            return richText;
        }

        Document cleanDocument = CLEANER.clean(Jsoup.parseBodyFragment(richText));
        cleanDocument.outputSettings().prettyPrint(false);
        Element body = cleanDocument.body();

        body.select("a[href]").forEach(link -> {
            if (!isSafeUrl(link.attr("href"), LINK_SCHEMES)) {
                link.removeAttr("href");
                link.removeAttr("target");
                link.removeAttr("rel");
                return;
            }
            link.attr("target", "_blank");
            link.attr("rel", "noopener noreferrer nofollow");
        });
        sanitizeUrlAttribute(body, "img[src]", "src", IMAGE_SCHEMES);
        sanitizeUrlAttribute(body, "img[permalinksrc]", "permalinksrc", IMAGE_SCHEMES);
        sanitizeUrlAttribute(body, "img[psrc]", "psrc", IMAGE_SCHEMES);
        body.select("input").forEach(input -> {
            input.attr("type", "checkbox");
            input.attr("disabled", "disabled");
        });

        return body.html();
    }

    private static void sanitizeUrlAttribute(Element body, String selector, String attribute, Set<String> allowedSchemes) {
        body.select(selector).forEach(element -> {
            if (!isSafeUrl(element.attr(attribute), allowedSchemes)) {
                element.removeAttr(attribute);
            }
        });
    }

    private static boolean isSafeUrl(String value, Set<String> allowedSchemes) {
        if (StringUtils.isBlank(value)) {
            return false;
        }

        String normalized = value.replaceAll("[\\p{Cntrl}\\s]", "");
        if (normalized.startsWith("//") || normalized.startsWith("\\\\")) {
            return false;
        }

        int colon = normalized.indexOf(':');
        int pathBoundary = firstPositiveIndex(
                normalized.indexOf('/'), normalized.indexOf('?'), normalized.indexOf('#'));
        if (colon >= 0 && (pathBoundary < 0 || colon < pathBoundary)) {
            String scheme = normalized.substring(0, colon).toLowerCase(Locale.ROOT);
            return allowedSchemes.contains(scheme);
        }
        return true;
    }

    private static int firstPositiveIndex(int... indexes) {
        int first = -1;
        for (int index : indexes) {
            if (index >= 0 && (first < 0 || index < first)) {
                first = index;
            }
        }
        return first;
    }
}
