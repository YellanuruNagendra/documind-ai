package com.documind.config;

import java.net.URI;
import java.util.Set;

public final class ProviderEndpoint {
    private ProviderEndpoint() {}
    public static URI require(String value) {
        try {
            URI uri=URI.create(value);String host=uri.getHost();String scheme=uri.getScheme();
            if(host!=null && uri.getUserInfo()==null && uri.getQuery()==null && uri.getFragment()==null
                    && uri.getPort()!=0 && uri.getPort()<=65535 && ("https".equalsIgnoreCase(scheme)
                    || ("http".equalsIgnoreCase(scheme) && Set.of("localhost","127.0.0.1","[::1]").contains(host.toLowerCase(java.util.Locale.ROOT)))))return uri;
        }catch(IllegalArgumentException ignored) { }
        // Invalid configured URLs may themselves contain credentials; do not preserve the parser exception.
        throw new IllegalStateException("Provider base URL requires HTTPS or loopback HTTP without credentials/query/fragment");
    }
}
