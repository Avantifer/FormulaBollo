package formula.bollo.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import formula.bollo.entity.Season;

@Repository
public interface SeasonRepository extends JpaRepository<Season, Long> {

    Season findByNumber(int number);

    @Query("SELECT s FROM Season s WHERE EXISTS (SELECT d.id FROM Driver d WHERE d.season = s AND d.name = :driverName) ORDER BY s.number ASC")
    List<Season> findSeasonsByDriverName(String driverName);

    @Query("SELECT s FROM Season s WHERE EXISTS (SELECT t.id FROM Team t WHERE t.season = s AND t.name = :teamName) ORDER BY s.number ASC")
    List<Season> findSeasonsByTeamName(String teamName);

    @Query("SELECT DISTINCT r.season FROM FantasyElection fe JOIN fe.race r")
    List<Season> findSeasonsByFantasyElection();
}