import { Injectable, Signal, signal, WritableSignal } from '@angular/core';
import { TUserDTO } from '../../entity/user/types/user-dto.type';

@Injectable({
  providedIn: 'root',
})
export class UserStateService {
  private readonly _currentUser: WritableSignal<TUserDTO | null> = signal(null);

  private readonly _session = signal<symbol | null>(null);
  readonly session = this._session.asReadonly();

  currentUser: Signal<TUserDTO | null> = this._currentUser.asReadonly();

  setCurrentUser(user: TUserDTO | null): void {
    const previous = this._currentUser();
    if (previous?.id !== user?.id || previous?.customerId !== user?.customerId) {
      this._session.set(user ? Symbol() : null);
    }
    this._currentUser.set(user);
  }
}
