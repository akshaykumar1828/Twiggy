package in.twiggy;

import jakarta.persistence.*;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

@Entity
@Table(name="users")
class Account {
    @Id UUID id;
    String email;
    String passwordHash;
}

interface Accounts extends JpaRepository<Account,UUID> {
    @Query("select a from Account a where lower(trim(a.email)) = :email")
    Optional<Account> lookup(String email);
}
