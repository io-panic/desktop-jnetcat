package com.ioleak.jnetcat.core.scan;

/**
 * Service information detected on an open port: service name, product and version (from
 * banners or an HTTP {@code Server} header), the captured banner and TLS session details.
 * Every field is optional.
 */
public record ServiceInfo(String name, String product, String version, String banner, String tls) {
}
