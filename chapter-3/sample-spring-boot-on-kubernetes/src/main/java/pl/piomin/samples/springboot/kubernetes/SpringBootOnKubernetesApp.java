package pl.piomin.samples.springboot.kubernetes;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import pl.piomin.samples.springboot.kubernetes.domain.Gender;
import pl.piomin.samples.springboot.kubernetes.domain.Person;
import pl.piomin.samples.springboot.kubernetes.repository.PersonRepository;

import java.util.List;

@SpringBootApplication
@EnableMongoRepositories
public class SpringBootOnKubernetesApp implements ApplicationListener<ApplicationReadyEvent> {

    public static void main(String[] args) {
        SpringApplication.run(SpringBootOnKubernetesApp.class, args);
    }

    private final PersonRepository repository;

    SpringBootOnKubernetesApp(PersonRepository repository) {
        this.repository = repository;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent applicationReadyEvent) {
        if (repository.count() == 0) {
            repository.saveAll(List.of(
                    new Person(null, "XXX", "FFF", 20, Gender.MALE),
                    new Person(null, "AAA", "EEE", 30, Gender.MALE),
                    new Person(null, "ZZZ", "DDD", 40, Gender.FEMALE),
                    new Person(null, "BBB", "CCC", 50, Gender.MALE),
                    new Person(null, "YYY", "JJJ", 60, Gender.FEMALE)));
        }
    }
}
