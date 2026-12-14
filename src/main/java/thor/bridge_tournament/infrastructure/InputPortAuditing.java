package thor.bridge_tournament.infrastructure;

import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.service.access.InputPortLog;
import thor.bridge_tournament.core.service.access.InputPortLog.Argument;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class InputPortAuditing implements BeanPostProcessor {
    private static final String PORT_PACKAGE = TournamentService.class.getPackageName();

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        Map<Signature, Method> methods = new LinkedHashMap<>();
        for (Class<?> type : ClassUtils.getAllInterfaces(bean)) {
            if (!type.getPackageName().equals(PORT_PACKAGE)) continue;
            for (Method method : type.getMethods()) {
                methods.putIfAbsent(Signature.of(method), method);
            }
        }
        if (methods.isEmpty()) return bean;

        MethodInterceptor audit = invocation -> {
            Method method = methods.get(Signature.of(invocation.getMethod()));
            if (method == null) return invocation.proceed();
            return InputPortLog.call(method.getDeclaringClass().getSimpleName(), method.getName(),
                    arguments(method, invocation.getArguments()), invocation::proceed);
        };
        if (bean instanceof Advised advised && !advised.isFrozen()) {
            advised.addAdvice(0, audit);
            return bean;
        }
        ProxyFactory proxy = new ProxyFactory(bean);
        proxy.setProxyTargetClass(!AopUtils.isJdkDynamicProxy(bean));
        proxy.addAdvice(audit);
        return proxy.getProxy();
    }

    private static List<Argument> arguments(Method method, Object[] values) {
        Parameter[] parameters = method.getParameters();
        List<Argument> arguments = new ArrayList<>(parameters.length);
        for (int i = 0; i < parameters.length; i++) {
            arguments.add(new Argument(parameters[i].getName(), values[i]));
        }
        return arguments;
    }

    private record Signature(String name, List<Class<?>> parameterTypes) {
        private static Signature of(Method method) {
            return new Signature(method.getName(), List.of(method.getParameterTypes()));
        }
    }
}
