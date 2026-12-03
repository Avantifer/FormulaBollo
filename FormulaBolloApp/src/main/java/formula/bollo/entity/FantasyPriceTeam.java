package formula.bollo.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "fantasy_price_team", uniqueConstraints = @UniqueConstraint(
        name = "fantasy_price_team_race_team_un", columnNames = {"race_id", "team_id"}))
@Data
@NoArgsConstructor
@AllArgsConstructor
public class FantasyPriceTeam {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, length = 8)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "team_id")
    private Team team;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "race_id")
    private Race race;

    @Column(name = "price", nullable = false, length = 9)
    private int price;

    @Column(name = "manual", nullable = false)
    private boolean manual;

    public FantasyPriceTeam(Long id, Team team, Race race, int price) {
        this(id, team, race, price, false);
    }
}
