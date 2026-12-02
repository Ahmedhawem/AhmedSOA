package com.pawcare.config;

import org.glassfish.jersey.jackson.JacksonFeature;
import org.glassfish.jersey.media.multipart.MultiPartFeature;
import org.glassfish.jersey.server.ResourceConfig;

/**
 * Configuration principale de l'application REST Jersey 3.1.x.
 * Le mapping /api/* est déclaré explicitement dans WEB-INF/web.xml.
 */
public class RestApplication extends ResourceConfig {

    public RestApplication() {
        packages("com.pawcare.api");
        register(JacksonFeature.class);
        register(MultiPartFeature.class);
        register(com.pawcare.exception.RestExceptionMapper.class);
    }
}
