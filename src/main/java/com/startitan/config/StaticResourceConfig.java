package com.startitan.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class StaticResourceConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // Keep compatibility with the existing /public folder from the Node project.
        registry.addResourceHandler("/images/**", "/stylesheets/**", "/javascripts/**")
            .addResourceLocations("file:public/images/", "file:public/stylesheets/", "file:public/javascripts/");
    }
}

