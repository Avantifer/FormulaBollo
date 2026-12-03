package formula.bollo.entity;

import java.time.LocalDateTime;
import com.fasterxml.jackson.annotation.JsonIgnore;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Entity
@Table(name = "Account")
@Data
@AllArgsConstructor
@NoArgsConstructor
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, length = 3)
    private Long id;

    @Column(name = "username", nullable = false, length = 25, unique = true)
    private String username;

    @Column(name = "password", nullable = false, length = 100)
    @ToString.Exclude
    private String password;

    @Column(name = "admin", nullable = false, length = 1)
    private int admin;

    @Column(name = "email", nullable = false, length = 100, unique = true)
    @ToString.Exclude
    private String email;

    @Column(name = "email_confirmed", nullable = false, columnDefinition = "TINYINT(1)")
    private boolean emailConfirmed;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    // Solo el incremento atómico del repositorio puede actualizar la versión.
    @JsonIgnore
    @Column(name = "token_version", nullable = false, updatable = false)
    private int tokenVersion;

    // Solo el incremento condicional del repositorio consume los reenvíos.
    @JsonIgnore
    @Column(name = "confirmation_resends", nullable = false, updatable = false, columnDefinition = "INT DEFAULT 0")
    private int confirmationResends;
}
