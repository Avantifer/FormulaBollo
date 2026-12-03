package formula.bollo.service;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.Account;
import formula.bollo.entity.FantasyElection;
import formula.bollo.entity.FantasyPriceDriver;
import formula.bollo.entity.FantasyPriceTeam;
import formula.bollo.entity.Race;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.mapper.FantasyElectionMapper;
import formula.bollo.model.DriverDTO;
import formula.bollo.model.FantasyElectionDTO;
import formula.bollo.model.TeamDTO;
import formula.bollo.repository.AccountRepository;
import formula.bollo.repository.FantasyElectionRepository;
import formula.bollo.repository.FantasyPriceDriverRepository;
import formula.bollo.repository.FantasyPriceTeamRepository;
import formula.bollo.repository.RaceRepository;
import formula.bollo.utils.Constants;
import formula.bollo.utils.RaceTime;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class FantasyElectionService {
    private final Clock clock;
    private final boolean electionEnabled;
    private AccountRepository accountRepository;
    private RaceRepository raceRepository;
    private FantasyElectionRepository fantasyElectionRepository;
    private FantasyPriceDriverRepository fantasyPriceDriverRepository;
    private FantasyPriceTeamRepository fantasyPriceTeamRepository;
    private FantasyElectionMapper fantasyElectionMapper;
    private AccountMapper accountMapper;

    public FantasyElectionService(
            AccountRepository accountRepository,
            RaceRepository raceRepository,
            FantasyElectionRepository fantasyElectionRepository,
            FantasyPriceDriverRepository fantasyPriceDriverRepository,
            FantasyPriceTeamRepository fantasyPriceTeamRepository,
            FantasyElectionMapper fantasyElectionMapper,
            AccountMapper accountMapper,
            Clock clock,
            @Value("${fantasy.election.enabled:false}") boolean electionEnabled) {
        this.accountRepository = accountRepository;
        this.raceRepository = raceRepository;
        this.fantasyElectionRepository = fantasyElectionRepository;
        this.fantasyPriceDriverRepository = fantasyPriceDriverRepository;
        this.fantasyPriceTeamRepository = fantasyPriceTeamRepository;
        this.fantasyElectionMapper = fantasyElectionMapper;
        this.accountMapper = accountMapper;
        this.clock = clock;
        this.electionEnabled = electionEnabled;
    }

    public boolean isElectionEnabled() {
        return electionEnabled;
    }

    /**
     * Saves the user's fantasy election for a specific race and season.
     *
     * @param fantasyElectionDTO the DTO containing the details of the user's
     *                           fantasy election
     * @return a ResponseEntity containing a success message if the election is
     *         saved correctly
     */
    @Transactional
    public ResponseEntity<String> saveFantasyElection(FantasyElectionDTO fantasyElectionDTO, String username) {
        if (!electionEnabled) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "La elección de Fantasy no está habilitada.");
        }
        if (fantasyElectionDTO == null || fantasyElectionDTO.getRace() == null
                || fantasyElectionDTO.getRace().getId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Debes indicar la carrera de tu equipo");
        }
        List<Account> accounts = this.accountRepository.findByUsername(username);
        if (accounts.isEmpty()) {
            return new ResponseEntity<>("No se ha podido encontrar el usuario", HttpStatusCode.valueOf(403));
        }
        Account account = accounts.get(0);
        if (!account.isEmailConfirmed()) {
            return ResponseEntity.status(403).body("Confirma tu correo para jugar");
        }
        Race race = this.raceRepository.findById(fantasyElectionDTO.getRace().getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "No se ha encontrado la carrera"));
        if (race.getFinished() == 1 || !clock.instant().isBefore(
                RaceTime.toInstant(race.getDateStart()).minusSeconds(12 * 3600))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "El plazo para guardar tu equipo ha terminado");
        }
        validateElectionBudget(fantasyElectionDTO, race);
        // El propietario y el id de la elección se resuelven en el servidor.
        fantasyElectionDTO.setAccount(this.accountMapper.accountToAccountDTO(account));
        fantasyElectionDTO.setId(null);
        FantasyElection fantasyElection = this.fantasyElectionMapper
                .fantasyElectionDTOToFantasyElection(fantasyElectionDTO);
        fantasyElection.setAccount(account);
        fantasyElection.setRace(race);
        try {
            Optional<FantasyElection> fantasyElectionPrevious = this.fantasyElectionRepository.findByUserIdAndRaceId(
                    account.getId().intValue(),
                    fantasyElectionDTO.getRace().getId().intValue());

            fantasyElection.setId(fantasyElectionPrevious.map(FantasyElection::getId).orElse(null));
            this.fantasyElectionRepository.saveAndFlush(fantasyElection);
        } catch (DataIntegrityViolationException | ConcurrencyFailureException ex) {
            log.warn("Conflict saving Fantasy election race={}", race.getId(), ex);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Tu equipo ya se estaba guardando. Vuelve a intentarlo", ex);
        }

        return new ResponseEntity<>("Tu equipo ha sido guardado correctamente", Constants.HEADERS_TEXT_PLAIN,
                HttpStatusCode.valueOf(200));
    }

    private void validateElectionBudget(FantasyElectionDTO election, Race race) {
        List<DriverDTO> drivers = Arrays.asList(election.getDriverOne(), election.getDriverTwo(), election.getDriverThree());
        List<TeamDTO> teams = Arrays.asList(election.getTeamOne(), election.getTeamTwo());
        if (drivers.stream().anyMatch(driver -> driver == null || driver.getId() == null)
                || teams.stream().anyMatch(team -> team == null || team.getId() == null)
                || drivers.stream().map(DriverDTO::getId).distinct().count() != 3
                || teams.stream().map(TeamDTO::getId).distinct().count() != 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Debes elegir 3 pilotos y 2 escuderías distintos y completos");
        }

        List<FantasyPriceDriver> driverPrices = fantasyPriceDriverRepository.findByRaceId(race.getId().intValue());
        List<FantasyPriceTeam> teamPrices = fantasyPriceTeamRepository.findByRaceId(race.getId().intValue());
        String missingPrice = "Todos los pilotos y escuderías deben tener precio para esta carrera";
        long total = 0;
        for (DriverDTO driver : drivers) {
            total += driverPrices.stream().filter(price -> Objects.equals(price.getDriver().getId(), driver.getId()))
                    .mapToLong(FantasyPriceDriver::getPrice).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, missingPrice));
        }
        for (TeamDTO team : teams) {
            total += teamPrices.stream().filter(price -> Objects.equals(price.getTeam().getId(), team.getId()))
                    .mapToLong(FantasyPriceTeam::getPrice).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, missingPrice));
        }
        if (total > Constants.FANTASY_BUDGET) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Te pasas del presupuesto");
        }
    }

    /**
     * Get the Fantasy Election of a user and race.
     * 
     * @param raceId Race id.
     * @param username Authenticated username.
     * @return Fantasy Election.
     */
    public FantasyElectionDTO getFantasyElection(int raceId, String username) {
        List<Account> accounts = this.accountRepository.findByUsername(username);
        if (accounts.isEmpty()) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(403));
        }
        Account account = accounts.getFirst();
        Optional<FantasyElection> fantasyElection = this.fantasyElectionRepository.findByUserIdAndRaceId(
                account.getId().intValue(), raceId);
        return fantasyElection.isPresent()
                ? this.fantasyElectionMapper.fantasyElectionToFantasyElectionDTO(fantasyElection.get())
                : null;
    }
}
