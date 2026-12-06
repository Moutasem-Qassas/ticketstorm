package io.github.moutasemqassas.ticketstorm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class TicketstormApplication {

	public static void main(String[] args) {
		SpringApplication.run(TicketstormApplication.class, args);
	}

}
