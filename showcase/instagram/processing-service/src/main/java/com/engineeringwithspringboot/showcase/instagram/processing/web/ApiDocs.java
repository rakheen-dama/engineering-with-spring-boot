package com.engineeringwithspringboot.showcase.instagram.processing.web;

import com.engineeringwithspringboot.showcase.instagram.processing.support.Refused.Code;
import com.engineeringwithspringboot.showcase.instagram.processing.web.ApiErrors.FieldProblem;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The API docs say what contracts/openapi/public-api.yaml says, which is what the gateway's callers see. */
@Configuration(proxyBeanMethods = false)
class ApiDocs {

    private static final String PROBLEM = "Problem";

    static {
        SpringDocUtils.getConfig().addAnnotationsToIgnore(Caller.class);      // who it is for comes from the gateway
    }

    @Bean
    OpenAPI about() {
        return new OpenAPI().info(new Info().title("Halfstop: how far a photo or a video is").version("1"))
                .components(new Components()
                        .addSecuritySchemes("actingAs", new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER).name("X-Acting-As")
                                .description("a person's id, e.g. ana. The switcher, a stand-in for a sign-in")))
                .addSecurityItem(new SecurityRequirement().addList("actingAs"));
    }

    /** Added late: springdoc drops schemas that no controller mentions. */
    @Bean
    OpenApiCustomizer problem() {
        return docs -> {
            ModelConverters.getInstance(true).read(FieldProblem.class).forEach(docs.getComponents()::addSchemas);
            Schema<?> problem = new ObjectSchema()
                    .addProperty("type", new StringSchema()).addProperty("title", new StringSchema())
                    .addProperty("status", new IntegerSchema()).addProperty("detail", new StringSchema())
                    .addProperty("code", new StringSchema())
                    .addProperty("errors", new ArraySchema().items(new Schema<>().$ref("FieldProblem")))
                    .description("An error (RFC 9457). Programs read the code, people the detail");
            problem.setRequired(List.of("title", "status", "detail", "code"));
            docs.getComponents().addSchemas(PROBLEM, problem);
        };
    }

    @Bean
    OperationCustomizer problems() {
        return (operation, method) -> {
            var may = method.getMethodAnnotation(MayAnswer.class);
            if (may != null) {
                Stream.of(may.value()).collect(Collectors.groupingBy(code -> code.status().value(), TreeMap::new,
                        Collectors.mapping(Code::key, Collectors.joining(", ")))).forEach((status, codes) ->
                        operation.getResponses().addApiResponse(status.toString(), new ApiResponse()
                                .description(codes).content(new Content().addMediaType("application/problem+json",
                                        new MediaType().schema(new Schema<>().$ref(PROBLEM))))));
            }
            return operation;
        };
    }
}
