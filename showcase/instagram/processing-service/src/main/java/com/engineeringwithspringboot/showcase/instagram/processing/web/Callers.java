package com.engineeringwithspringboot.showcase.instagram.processing.web;

import com.engineeringwithspringboot.showcase.instagram.processing.support.InvalidInput;
import java.util.List;
import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Gives a controller's {@link Caller} parameter its value. The gateway says who it is in {@code X-User-Id}, and only its
 * token opens the paths that read it (contracts/README.md, "Who is calling"). Put it first: then who may do this is settled
 * before the body is looked at.
 */
@Component
class Callers implements HandlerMethodArgumentResolver, WebMvcConfigurer {

    static final String HEADER = "X-User-Id";

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(this);
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(Caller.class);
    }

    @Override
    public String resolveArgument(MethodParameter parameter, ModelAndViewContainer container, NativeWebRequest request,
                                  WebDataBinderFactory binders) {
        var id = request.getHeader(HEADER);
        if (id == null || !id.matches(UserId.FORM)) {
            throw new InvalidInput(HEADER, "must name who is asking");
        }
        return id;
    }
}
