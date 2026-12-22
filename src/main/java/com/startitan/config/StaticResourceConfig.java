package com.startitan.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class StaticResourceConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // Keep compatibility with the existing /public folder from the Node project.
        registry.addResourceHandler("/images/**", "/stylesheets/**", "/javascripts/**")
            .addResourceLocations("file:public/images/", "file:public/stylesheets/", "file:public/javascripts/")
            // Always check for a newer version, so pages never run with outdated scripts or styles.
            .setCacheControl(CacheControl.noCache());
    }
}

