package io.github.moutasemqassas.ticketstorm;

import org.springframework.boot.SpringApplication;

public class TestTicketstormApplication {

	public static void main(String[] args) {
		SpringApplication.from(TicketstormApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
