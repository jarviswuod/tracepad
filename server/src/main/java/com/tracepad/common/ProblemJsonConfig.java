package com.tracepad.common;

import java.net.URI;
import java.util.Map;

import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.ProblemDetail;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Spring fills {@code instance} with the request path. A path can carry an id,
 * and an error body must not, so the field is left out of the JSON. A mixin
 * replaces Spring's own, so this one repeats what Spring's does: properties
 * such as {@code code} are written at the top level and empty fields are
 * left out.
 */
@Configuration
class ProblemJsonConfig {

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    abstract static class ProblemMixin {

        @JsonAnyGetter
        abstract Map<String, Object> getProperties();

        @JsonAnySetter
        abstract void setProperty(String name, Object value);

        @JsonIgnore
        abstract URI getInstance();
    }

    @Bean
    Jackson2ObjectMapperBuilderCustomizer problemWithoutInstance() {
        return builder -> builder.mixIn(ProblemDetail.class, ProblemMixin.class);
    }
}
