package com.engineeringwithspringboot.showcase.strava.activity.web;

import com.engineeringwithspringboot.showcase.strava.activity.people.People;
import com.engineeringwithspringboot.showcase.strava.activity.support.InvalidInput;
import com.engineeringwithspringboot.showcase.strava.activity.support.Refused;
import com.engineeringwithspringboot.showcase.strava.activity.support.Refused.Code;
import java.util.List;
import java.util.Map;
import org.springframework.core.MethodParameter;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Gives a controller's {@link Caller} parameter its value. The gateway says who it is in {@code X-Athlete-Id}, and only its
 * token opens the paths that read it (contracts/README.md, "Who is calling"). Put it first: then who may ask is settled
 * before the body, or anything else about the request, is looked at.
 */
@Component
class Callers implements HandlerMethodArgumentResolver, WebMvcConfigurer {

    static final String HEADER = "X-Athlete-Id";

    private final People people;

    Callers(People people) {
        this.people = people;
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(this);
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(Caller.class);
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container, NativeWebRequest request,
                                  WebDataBinderFactory binders) {
        var id = request.getHeader(HEADER);
        if (id == null) {
            throw new InvalidInput(HEADER, "must name the athlete this is for");
        }
        if (parameter.getParameterAnnotation(Caller.class).writes() && !id.equals(inPath(request))) {
            throw new Refused(Code.NOT_YOURS);
        }
        return parameter.getParameterType() == String.class ? id
                : people.find(id).orElseThrow(() -> new Refused(Code.PERSON_UNKNOWN));
    }

    private static Object inPath(NativeWebRequest request) {
        var variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        return ((Map<?, ?>) variables).get("athleteId");
    }
}
