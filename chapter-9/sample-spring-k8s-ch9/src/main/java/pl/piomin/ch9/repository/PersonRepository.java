package pl.piomin.ch9.repository;

import org.springframework.data.repository.ListCrudRepository;
import pl.piomin.ch9.domain.Person;

import java.util.List;

public interface PersonRepository extends ListCrudRepository<Person, Integer> {
    List<Person> findByAgeGreaterThan(int age);
}
