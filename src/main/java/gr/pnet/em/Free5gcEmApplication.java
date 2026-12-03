package gr.pnet.em;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
// The NRF heartbeat
@EnableScheduling
public class Free5gcEmApplication {

	public static void main(String[] args) {
		SpringApplication.run(Free5gcEmApplication.class, args);
	}

}
