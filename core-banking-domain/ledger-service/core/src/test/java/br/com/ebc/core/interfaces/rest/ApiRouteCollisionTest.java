// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import org.junit.jupiter.api.Test;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.beans.Introspector;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApiRouteCollisionTest {

    @Test
    void springComponentsHaveUniqueBeanNames() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.setResourceLoader(new PathMatchingResourcePatternResolver());
        scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class));
        Set<BeanDefinition> components = scanner.findCandidateComponents("br.com.ebc.core");
        Map<String, String> beanOwners = new HashMap<>();

        for (BeanDefinition beanDefinition : components) {
            Class<?> component = ClassUtils.forName(
                    beanDefinition.getBeanClassName(), getClass().getClassLoader());
            Component annotation =
                    AnnotatedElementUtils.findMergedAnnotation(component, Component.class);
            String beanName = annotation == null || annotation.value().isBlank()
                    ? Introspector.decapitalize(component.getSimpleName())
                    : annotation.value();
            String existingOwner = beanOwners.putIfAbsent(beanName, component.getName());
            assertFalse(existingOwner != null,
                    () -> "Nome de bean Spring duplicado " + beanName + " em "
                            + existingOwner + " e " + component.getName());
        }

        assertTrue(!components.isEmpty(), "Nenhum componente Spring foi encontrado");
    }

    @Test
    void restControllersDoNotDeclareAmbiguousRoutes() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner =
                new ClassPathScanningCandidateComponentProvider(false);
        scanner.setResourceLoader(new PathMatchingResourcePatternResolver());
        scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        Set<BeanDefinition> controllers = scanner.findCandidateComponents("br.com.ebc.core");
        Map<String, String> routeOwners = new HashMap<>();

        for (BeanDefinition beanDefinition : controllers) {
            Class<?> controller = ClassUtils.forName(
                    beanDefinition.getBeanClassName(), getClass().getClassLoader());
            RequestMapping baseMapping =
                    AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            String[] basePaths = baseMapping == null || baseMapping.path().length == 0
                    ? new String[]{""}
                    : baseMapping.path();

            for (Method method : ReflectionUtils.getAllDeclaredMethods(controller)) {
                RequestMapping methodMapping =
                        AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (methodMapping == null) {
                    continue;
                }

                String[] methodPaths = methodMapping.path().length == 0
                        ? new String[]{""}
                        : methodMapping.path();
                RequestMethod[] methods = methodMapping.method().length == 0
                        ? RequestMethod.values()
                        : methodMapping.method();

                for (String basePath : basePaths) {
                    for (String methodPath : methodPaths) {
                        String path = normalizarCaminho(basePath, methodPath);
                        for (RequestMethod requestMethod : methods) {
                            String route = requestMethod.name() + " " + path;
                            String owner = controller.getName() + "#" + method.getName();
                            String existingOwner = routeOwners.putIfAbsent(route, owner);
                            assertFalse(existingOwner != null,
                                    () -> "Rota REST ambigua " + route + " declarada por "
                                            + existingOwner + " e " + owner);
                        }
                    }
                }
            }
        }

        assertTrue(!controllers.isEmpty(), "Nenhum controller REST foi encontrado");
    }

    private String normalizarCaminho(String basePath, String methodPath) {
        String path = (basePath + "/" + methodPath).replaceAll("/{2,}", "/");
        path = path.replaceAll("\\{[^}/]+}", "{}");
        return path.length() > 1 && path.endsWith("/")
                ? path.substring(0, path.length() - 1)
                : path;
    }
}
