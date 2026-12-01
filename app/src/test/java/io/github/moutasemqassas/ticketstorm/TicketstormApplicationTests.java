package io.github.moutasemqassas.ticketstorm;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class TicketstormApplicationTests {

	@Test
	void contextLoads() {
	}

}
