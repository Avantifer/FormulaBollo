import { Location } from '@angular/common';
import { afterNextRender, ChangeDetectionStrategy, Component, DestroyRef, ElementRef, inject, Injector, OnInit, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { AccountApiService } from '../../../../shared/services/api/account-api.service';
import { FantasyAuthLayoutComponent } from '../fantasy-auth-layout/fantasy-auth-layout.component';

@Component({
  selector: 'app-fantasy-confirm-email',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, FantasyAuthLayoutComponent],
  templateUrl: './fantasy-confirm-email.component.html',
  styleUrl: '../fantasy-auth-layout/fantasy-auth-form.scss'
})
export class FantasyConfirmEmailComponent implements OnInit {
  private readonly accountApi = inject(AccountApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly location = inject(Location);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private readonly resultHeading = viewChild<ElementRef<HTMLElement>>('resultHeading');
  readonly state = signal<'loading' | 'confirmed' | 'invalid' | 'error'>('loading');

  ngOnInit(): void {
    const token = this.route.snapshot.paramMap.get('token') ?? '';
    // Sustituye la entrada actual sin guardar el token en otra URL ni en el título.
    this.location.replaceState('/fantasy/confirmEmail');
    if (!token) {
      this.finish('invalid');
      return;
    }
    this.accountApi.confirmEmail(token).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: () => this.finish('confirmed'),
      error: error => this.finish(error.status === 400 ? 'invalid' : 'error')
    });
  }

  private finish(state: 'confirmed' | 'invalid' | 'error'): void {
    this.state.set(state);
    afterNextRender(() => this.resultHeading()?.nativeElement.focus(), { injector: this.injector });
  }
}
