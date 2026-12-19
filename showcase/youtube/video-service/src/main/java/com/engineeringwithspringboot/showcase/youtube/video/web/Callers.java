package com.engineeringwithspringboot.showcase.youtube.video.web;

import com.engineeringwithspringboot.showcase.youtube.video.people.People;
import com.engineeringwithspringboot.showcase.youtube.video.people.Person;
import com.engineeringwithspringboot.showcase.youtube.video.support.InvalidInput;
import com.engineeringwithspringboot.showcase.youtube.video.support.Refused;
import com.engineeringwithspringboot.showcase.youtube.video.support.Refused.Code;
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
 * token opens the paths that read it (contracts/README.md, "Who is calling"). Put it first: then who may ask is settled
 * before anything else about the request is looked at.
 */
@Component
class Callers implements HandlerMethodArgumentResolver, WebMvcConfigurer {

    static final String HEADER = "X-User-Id";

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
    public Person resolveArgument(MethodParameter parameter, ModelAndViewContainer container, NativeWebRequest request,
                                  WebDataBinderFactory binders) {
        var id = request.getHeader(HEADER);
        if (id == null) {
            throw new InvalidInput(HEADER, "must name the person this is for");
        }
        var person = people.find(id).orElseThrow(() -> new Refused(Code.PERSON_UNKNOWN, "there is nobody by this id"));
        if (parameter.getParameterAnnotation(Caller.class).maker() && !person.isMaker()) {
            throw new Refused(Code.MAKERS_ONLY, "only makers have a bench");
        }
        return person;
    }
}
