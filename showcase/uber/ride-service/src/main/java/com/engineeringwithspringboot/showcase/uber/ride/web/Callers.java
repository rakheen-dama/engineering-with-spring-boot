package com.engineeringwithspringboot.showcase.uber.ride.web;

import com.engineeringwithspringboot.showcase.uber.ride.people.People;
import com.engineeringwithspringboot.showcase.uber.ride.support.InvalidInput;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused;
import com.engineeringwithspringboot.showcase.uber.ride.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.ride.web.Caller.Who;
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
        if (id == null || !id.matches(UserId.FORM)) {
            throw new InvalidInput(HEADER, "must name who is asking");
        }
        if (parameter.getParameterType() == String.class) {
            return id;
        }
        var person = people.find(id).orElseThrow(() -> new Refused(Code.PERSON_UNKNOWN));
        var who = parameter.getParameterAnnotation(Caller.class).value();
        if (who == Who.RIDER && person.drives()) {
            throw new Refused(Code.RIDERS_ONLY);
        }
        if (who == Who.DRIVER && !person.drives()) {
            throw new Refused(Code.DRIVERS_ONLY);
        }
        return person;
    }
}
