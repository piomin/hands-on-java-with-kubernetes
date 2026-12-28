package pl.piomin.services.kubernetes.vault.repository;

import org.springframework.data.repository.ListCrudRepository;
import pl.piomin.services.kubernetes.vault.model.Person;

public interface PersonRepository extends ListCrudRepository<Person, Integer> {
}
