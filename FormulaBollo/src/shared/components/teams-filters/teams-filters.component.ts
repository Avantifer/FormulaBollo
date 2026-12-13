import { CacheService } from '../../services/cache.service';
import { ChangeDetectionStrategy, Component, effect, EventEmitter, inject, input, InputSignal, Output, signal, untracked, WritableSignal } from '@angular/core';
import { UtilsService } from '../../services/utils.service';
import { TeamApiService } from '../../services/api/team-api.service';
import { Team } from '../../models/team';
import { catchError, map } from 'rxjs';
import { ERROR_TEAM_FETCH } from '../../../app/constants';
import { Season } from '../../models/season';
import { SpaceToUnderscorePipe } from '../../pipes/spaceToUnderscore.pipe';
import { environment } from '../../../environments/environment';
import { ImageService } from '../../services/image.service';

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'teams-filters',
  imports: [
    SpaceToUnderscorePipe
  ],
  templateUrl: './teams-filters.component.html',
  styleUrl: './teams-filters.component.scss'
})
export class TeamsFiltersComponent {
  private readonly cache = inject(CacheService);
  private readonly teamApiService: TeamApiService = inject(TeamApiService);
  private readonly utilsService: UtilsService = inject(UtilsService);
  protected readonly imageService = inject(ImageService);

  readonly season: InputSignal<Season> = input(environment.seasonActual);
  readonly initialSelectedTeams = input<string[]>([]);
  private selectionInitialized = false;
  protected readonly selectedTeams = signal<ReadonlySet<string>>(new Set());
  protected teams: WritableSignal<Team[]> = signal([]);
  @Output() selectedTeamsChanged = new EventEmitter<string[]>();

  constructor() {
    effect(onCleanup => {
      const season = this.season();
      const initial = this.selectionInitialized ? [] : untracked(this.initialSelectedTeams);
      this.selectionInitialized = true;
      this.selectedTeams.set(new Set(['Todos los equipos']));
      this.teams.set([]);
      if (!initial.length) untracked(() => this.emitSelection());

      let loaded = false;
      const subscription = this.cache.refreshOnPublish(() => this.teamApiService.getAllTeams(season.number)).pipe(
        map((teams: Team[] | undefined) => teams ?? []),
        catchError((error) => this.utilsService.handleError<Team[]>(ERROR_TEAM_FETCH, error, []))
      ).subscribe(teams => {
        this.teams.set(teams);
        const chosen = loaded ? [...untracked(this.selectedTeams)] : initial;
        const valid = chosen.filter(name => teams.some(team => team.name === name));
        const selected = new Set(valid.length ? valid : ['Todos los equipos']);
        this.selectedTeams.set(selected);
        if (!loaded ? initial.length : chosen.some(name => !selected.has(name))) untracked(() => this.emitSelection());
        loaded = true;
      });
      onCleanup(() => subscription.unsubscribe());
    });
  }

  protected toggleSelection(team: string): void {
    if (team === 'Todos los equipos') {
      this.selectedTeams.set(new Set([team]));
      this.emitSelection();
      return;
    }

    const selected = new Set(this.selectedTeams());
    if (selected.has(team)) {
      selected.delete(team);
      if (!selected.size) selected.add('Todos los equipos');
      this.selectedTeams.set(selected);
      this.emitSelection();
      return;
    }
  
    selected.add(team);
    selected.delete('Todos los equipos');
    this.selectedTeams.set(selected);
    this.emitSelection();
  }
  
  protected isSelected(team: string): boolean {
    return this.selectedTeams().has(team);
  }
  
  private emitSelection(): void {
    this.selectedTeamsChanged.emit(Array.from(this.selectedTeams()));
  }
}
