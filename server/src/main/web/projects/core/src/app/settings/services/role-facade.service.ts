import { computed, inject, Injectable, linkedSignal, Signal, signal, WritableSignal } from '@angular/core';
import { TOption } from 'hmdm-ui-kit';
import { finalize, Observable, take } from 'rxjs';
import { RoleService } from '../../entity/role/services/role.service';
import { TCreateRoleRequest } from '../../entity/role/types/create-role-request.type';
import { TPermissionDTO } from '../../entity/role/types/permission-dto.type';
import { TRoleDTO } from '../../entity/role/types/role-dto.type';
import { TUpdateRoleRequest } from '../../entity/role/types/update-role-request.type';
import { UserStateService } from '../../shared/services/user-state.service';
import { TRoleFormValue } from '../types/role-form.type';

@Injectable({
  providedIn: 'root',
})
export class RoleFacadeService {
  private readonly roleService = inject(RoleService);
  private readonly session = inject(UserStateService).session;

  private readonly _roles = linkedSignal({ source: this.session, computation: (): TRoleDTO[] => [] });
  private readonly _userRoles = linkedSignal({ source: this.session, computation: (): TRoleDTO[] => [] });
  private readonly _permissions = linkedSignal({ source: this.session, computation: (): TPermissionDTO[] => [] });

  roles = this._roles.asReadonly();
  permissions = this._permissions.asReadonly();
  permissionOptions: Signal<TOption<number>[]> = computed(() =>
    this._permissions().map((permission) => ({
      value: permission.id,
      viewValue: `permission.${permission.name}`,
    })),
  );
  roleOptions: Signal<TOption<number>[]> = computed(() =>
    this._userRoles().map((role) => ({
      value: role.id,
      viewValue: role.name,
    })),
  );
  isLoadingRoles: WritableSignal<boolean> = signal(false);

  constructor() {
    this.loadRoles();
    this.loadUserRoles();
    this.loadPermissions();
  }

  loadUserRoles(): void {
    const session = this.session();
    if (!session) return;
    this.roleService
      .getUserRoles()
      .pipe(take(1))
      .subscribe({
        next: (roles) => {
          if (session === this.session()) {
            this._userRoles.set(roles ?? []);
          }
        },
        error: () => {},
      });
  }

  loadPermissions(): void {
    const session = this.session();
    if (!session) return;
    this.roleService
      .getPermissions()
      .pipe(take(1))
      .subscribe({
        next: (permissions) => {
          if (session === this.session()) {
            this._permissions.set(permissions ?? []);
          }
        },
        error: () => {},
      });
  }

  loadRoles(): void {
    const session = this.session();
    if (!session) return;
    this.isLoadingRoles.set(true);

    this.roleService
      .getRoles()
      .pipe(
        take(1),
        finalize(() => this.isLoadingRoles.set(false)),
      )
      .subscribe({
        next: (roles) => {
          if (session === this.session()) {
            this._roles.set(roles ?? []);
          }
        },
        error: () => {},
      });
  }

  createRole(roleData: TRoleFormValue): Observable<TRoleDTO> {
    const request: TCreateRoleRequest = {
      name: roleData.name,
      permissions: this.mapPermissions(roleData.permissions),
    };

    return this.roleService.createRole(request);
  }

  updateRole(id: number, roleData: TRoleFormValue): Observable<TRoleDTO> {
    const request: TUpdateRoleRequest = {
      id,
      name: roleData.name,
      permissions: this.mapPermissions(roleData.permissions),
    };

    return this.roleService.updateRole(request);
  }

  deleteRole(id: number): Observable<void> {
    return this.roleService.deleteRole(id);
  }

  private mapPermissions(permissions: number[]): { id: number }[] {
    return permissions.map((id) => ({ id }));
  }
}
