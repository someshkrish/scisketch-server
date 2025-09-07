package com.scisketch.render.persistence;

import org.hibernate.annotations.IdGeneratorType;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;

@Retention( RetentionPolicy.RUNTIME)
@Target({ FIELD, METHOD})
@IdGeneratorType(DynamicIdGenerator.class)
public @interface DynamicID {
}
