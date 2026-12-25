import { Injectable, Signal, signal, WritableSignal } from '@angular/core';
import { TUserDTO } from '../../entity/user/types/user-dto.type';

@Injectable({
  providedIn: 'root',
})
export class UserStateService {
  private readonly _currentUser: WritableSignal<TUserDTO | null> = signal(null);

  currentUser: Signal<TUserDTO | null> = this._currentUser.asReadonly();

  setCurrentUser(user: TUserDTO | null): void {
    this._currentUser.set(user);
  }
}
