package com.scisketch.render;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;

import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EntityScan(basePackages = "com.scisketch.render.modal")
@EnableAsync
@EnableScheduling
public class RenderApplication {

	public static void main(String[] args) {
		SpringApplication.run(RenderApplication.class, args);
	}

}
