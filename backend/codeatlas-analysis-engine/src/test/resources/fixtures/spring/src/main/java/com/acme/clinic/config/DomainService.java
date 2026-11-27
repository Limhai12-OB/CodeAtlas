package com.acme.clinic.config;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import org.springframework.stereotype.Service;

/** Custom stereotype: types annotated with it are services. */
@Service
@Retention(RetentionPolicy.RUNTIME)
public @interface DomainService {
}
