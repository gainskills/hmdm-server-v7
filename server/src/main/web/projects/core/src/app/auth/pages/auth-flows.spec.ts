import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { signal } from '@angular/core';
import { Validators } from '@angular/forms';
import { ActivatedRoute, ActivatedRouteSnapshot, Router, RouterStateSnapshot, provideRouter, convertToParamMap } from '@angular/router';
import { provideTranslateService } from '@ngx-translate/core';
import { RebrandingService, SnackBarService } from 'hmdm-ui-kit';
import { firstValueFrom, Observable, of, Subject } from 'rxjs';
import { AuthService } from '../../shared/services/auth.service';
import { AuthStateService } from '../../shared/services/auth-state.service';
import { SettingsFacadeService } from '../../shared/services/settings-facade.service';
import { responseInterceptor } from '../../shared/interceptors/response.interceptor';
import { responseAlertInterceptor } from '../../shared/interceptors/response-alert.interceptor';
import { isAnonymousGuard } from '../../shared/guards/is-anonymous.guard';
import { OnboardingService } from '../../onboarding/services/onboarding.service';
import { ProfileFacadeService } from '../services/profile-facade.service';
import { SignIn } from './sign-in/sign-in';
import { ResetPassword } from './reset-password/reset-password';
import { TwoFactor } from './two-factor/two-factor';
import { ProfilePassword } from '../components/profile-password/profile-password';

describe('Auth page lifecycle', () => {
  function setup() {
    TestBed.configureTestingModule({ providers: [
      provideRouter([]), provideTranslateService(),
      provideHttpClient(withInterceptors([responseInterceptor,responseAlertInterceptor])), provideHttpClientTesting(),
      {provide:ActivatedRoute,useValue:{snapshot:{queryParams:{},queryParamMap:convertToParamMap({token:'link'})}}},
      {provide:RebrandingService,useValue:{rebranding:signal({signupLink:''})}},
      {provide:SettingsFacadeService,useValue:{settings:signal(null),getPasswordValidators:()=>[Validators.required]}},
      {provide:OnboardingService,useValue:{openWizardIfRequired:jasmine.createSpy('wizard')}},
      {provide:ProfileFacadeService,useValue:{}},
      {provide:SnackBarService,useValue:jasmine.createSpyObj('snack',['error','warning','success'])},
    ] });
    spyOn(TestBed.inject(Router),'navigate').and.resolveTo(true);
    spyOn(TestBed.inject(Router),'navigateByUrl').and.resolveTo(true);
    const auth=TestBed.inject(AuthService);
    spyOn(auth,'hashPasswordMd5').and.returnValue(of('synthetic'));
    return { auth, http:TestBed.inject(HttpTestingController),state:TestBed.inject(AuthStateService) };
  }
  it('disables login while options load, exposes retry after failure, and submits once', () => {
    const f=setup(); const page=TestBed.createComponent(SignIn); page.detectChanges();
    page.componentInstance.formGroup.setValue({login:'test',password:'test'});
    expect(page.nativeElement.querySelector('button[type=submit]').disabled).toBeTrue();
    f.http.expectOne('rest/public/auth/options').flush(null,{status:500,statusText:'Error'});
    page.detectChanges();
    expect(page.nativeElement.textContent).toContain('auth.options.failed');
    const retry=page.nativeElement.querySelector('button[type=button]');
    expect(retry).not.toBeNull(); if(!retry) return;
    retry.click();
    f.http.expectOne('rest/public/auth/options').flush({status:'OK',data:{publicKey:''}});
    page.componentInstance.onSignIn(); page.componentInstance.onSignIn();
    f.http.expectOne('rest/public/auth/login').flush({status:'ERROR'});
    page.detectChanges();
    expect(page.nativeElement.querySelector('button[type=submit]').disabled).toBeFalse();
    page.componentInstance.onSignIn();
    const obsolete=f.http.expectOne('rest/public/auth/login'); page.destroy();
    expect(obsolete.cancelled).toBeTrue();
    f.http.verify();
  });
  it('returns an expired pending MFA flow to credentials and clears the pending ID', () => {
    const f=setup(); const page=TestBed.createComponent(SignIn); page.detectChanges();
    f.http.expectOne('rest/public/auth/options').flush({status:'OK',data:{publicKey:''}});
    page.componentInstance.formGroup.setValue({login:'test',password:'test'});
    page.componentInstance.onSignIn();
    f.http.expectOne('rest/public/auth/login').flush({status:'OK',data:{id:7,customerId:1,twoFactor:true,twoFactorAccepted:true}});
    f.http.expectOne('rest/private/plugin-twofactor/license').flush({status:'OK',data:{valid:true}});
    page.detectChanges(); expect(page.nativeElement.querySelector('core-two-factor')).not.toBeNull();
    f.auth.verifyTwoFactorCode('123456').subscribe({error:()=>{}});
    f.http.expectOne('rest/private/plugin-twofactor/verify/7/123456').flush(null,{status:403,statusText:'Forbidden'});
    page.detectChanges();
    expect(f.auth.pendingUserId()).toBeNull(); expect(f.auth.getIs2FAPending()).toBeFalse();
    expect(page.nativeElement.querySelector('core-two-factor')).toBeNull();
    expect(page.nativeElement.querySelector('input')).not.toBeNull();
    page.destroy(); f.http.verify();
  });
  for (const optionsOutcome of ['success', 'transport failure', 'application failure']) {
  it(`finishes verified MFA identity initialization despite secondary options ${optionsOutcome}`, () => {
    const f=setup(); const page=TestBed.createComponent(SignIn); page.detectChanges();
    f.http.expectOne('rest/public/auth/options').flush({status:'OK',data:{publicKey:''}});
    page.componentInstance.formGroup.setValue({login:'test',password:'test'});
    page.componentInstance.onSignIn();
    f.http.expectOne('rest/public/auth/login').flush({status:'OK',data:{id:7,customerId:1,twoFactor:true,twoFactorAccepted:true}});
    f.http.expectOne('rest/private/plugin-twofactor/license').flush({status:'OK',data:{valid:true}});
    page.detectChanges();
    const child=page.debugElement.children.find(c=>c.componentInstance instanceof TwoFactor)!.componentInstance as TwoFactor;
    child.codeControl.setValue('123456'); child.onVerify();
    f.http.expectOne('rest/private/plugin-twofactor/verify/7/123456').flush({status:'OK'});
    const current=f.http.expectOne('rest/private/users/current');
    page.detectChanges(); expect(current.cancelled).toBeFalse();
    if(!current.cancelled) {
      current.flush({status:'OK',data:{id:7,customerId:1,userRole:{permissions:[]}}});
      const options = f.http.expectOne('rest/public/auth/options');
      if (optionsOutcome === 'transport failure') options.flush(null,{status:500,statusText:'Error'});
      else if (optionsOutcome === 'application failure') options.flush({status:'ERROR',message:'error.internal.server'});
      else options.flush({status:'OK',data:{publicKey:''}});
    }
    expect(TestBed.inject(Router).navigateByUrl).toHaveBeenCalledOnceWith('/home');
    expect(TestBed.inject(OnboardingService).openWizardIfRequired).toHaveBeenCalledTimes(1);
    expect(f.auth.getIs2FAPending()).toBeFalse();
    expect(f.auth.pendingUserId()).toBeNull();
    expect(f.auth.currentUser()?.id).toBe(7);
    page.destroy(); f.http.verify();
  });
  }

  it('MFA form submits once, cancels on teardown, and has QR retry and back actions', () => {
    const f=setup(); f.auth.pendingUserId.set(7);
    const verification=new Subject<any>(); const verify=spyOn(f.auth,'verifyTwoFactorCode').and.returnValue(verification);
    const logout=spyOn(f.auth,'logout').and.returnValue(of(void 0));
    const page=TestBed.createComponent(TwoFactor); page.componentRef.setInput('isSetup',true); page.detectChanges();
    const img=page.nativeElement.querySelector('img'); const old=img.getAttribute('src');
    img.dispatchEvent(new Event('error')); page.detectChanges();
    expect(page.nativeElement.textContent).toContain('auth.mfa.qr.failed');
    const retry=page.nativeElement.querySelector('button[type=button]');
    expect(retry).not.toBeNull(); if(retry) retry.click(); page.detectChanges();
    expect(page.nativeElement.querySelector('img').getAttribute('src')).not.toBe(old);
    page.componentInstance.codeControl.setValue('123456'); page.detectChanges();
    const form=page.nativeElement.querySelector('form'); expect(form).not.toBeNull();
    if(form) { form.dispatchEvent(new Event('submit',{bubbles:true,cancelable:true})); form.dispatchEvent(new Event('submit',{bubbles:true,cancelable:true})); }
    expect(verify).toHaveBeenCalledTimes(1);
    const cancel=Array.from<HTMLButtonElement>(page.nativeElement.querySelectorAll('button')).find(b=>b.textContent?.includes('button.cancel'));
    expect(cancel).toBeDefined(); cancel?.click(); expect(logout).toHaveBeenCalledTimes(1);
    page.destroy(); expect(verification.observed).toBeFalse(); f.http.verify();
  });
  it('keeps reset policy separate from the signed-in customer settings', () => {
    const f = setup();
    const settings = TestBed.inject(SettingsFacadeService);
    const validators = spyOn(settings, 'getPasswordValidators').and.callThrough();
    const page = TestBed.createComponent(ResetPassword);
    page.detectChanges();
    f.http.expectOne('rest/public/passwordReset/settings/link').flush({status:'OK', data:{passwordLength:12}});
    expect(settings.settings()).toBeNull();
    expect(validators.calls.mostRecent().args[0]?.passwordLength).toBe(12);
    f.http.verify();
  });

  for(const failure of ['invalid','transport','internal application error','missing settings']) {
    it(`reset settings ${failure} does not expose a usable form and offers recovery`, () => {
      const f=setup(); const page=TestBed.createComponent(ResetPassword); page.detectChanges();
      const request=f.http.expectOne('rest/public/passwordReset/settings/link');
       if(failure==='invalid') request.flush({status:'ERROR',message:'error.user.not.found'});
       else if (failure==='internal application error') request.flush({status:'ERROR',message:'error.internal.server'});
       else if (failure==='missing settings') request.flush({status:'OK'});
       else request.flush(null,{status:500,statusText:'Error'});
      page.detectChanges();
      expect(page.nativeElement.querySelector('form')).toBeNull();
      expect(page.nativeElement.textContent).toContain(failure==='invalid'?'auth.reset.invalid':'auth.reset.failed');
      expect(page.nativeElement.querySelector('a')).not.toBeNull();
       if(failure!=='invalid') {
        page.nativeElement.querySelector('button').click();
        f.http.expectOne('rest/public/passwordReset/settings/link').flush({status:'OK',data:{}});
        page.detectChanges(); expect(page.nativeElement.querySelector('form')).not.toBeNull();
        page.componentInstance.formGroup!.setValue({newPassword:'new',confirm:'new'});
        page.componentInstance.onSubmit();page.componentInstance.onSubmit();
        f.http.expectOne('rest/public/passwordReset/reset').flush({status:'ERROR'});
      }
      page.destroy(); f.http.verify();
    });
  }
  for (const session of ['authenticated', 'forced reset']) {
    it(`offers working explicit sign-out from an invalid link with ${session} state`, async () => {
      const f = setup();
      if (session === 'authenticated') f.state.isAuthenticated.next(true);
      else {
        f.state.isAuthenticated.next(false);
        f.state.pendingPasswordReset.next({token:'link'});
      }
      const page = TestBed.createComponent(ResetPassword); page.detectChanges();
      f.http.expectOne('rest/public/passwordReset/settings/link').flush({status:'ERROR',message:'error.user.not.found'});
      page.detectChanges();
      const signOut = Array.from<HTMLButtonElement>(page.nativeElement.querySelectorAll('button'))
        .find(button => button.textContent?.includes('menu.logout'));
      expect(signOut).toBeDefined();
      signOut?.click();
      const logout = f.http.match('rest/public/auth/logout');
      expect(logout.length).toBe(1); logout.forEach(request => request.flush(null));
      expect(TestBed.inject(Router).navigate).toHaveBeenCalledWith(['/auth/sign-in']);
      expect(f.state.pendingPasswordReset.value).toBeNull();
      const result = TestBed.runInInjectionContext(() => isAnonymousGuard({
        routeConfig:{path:'forgot-password'}, queryParamMap:convertToParamMap({}),
      } as ActivatedRouteSnapshot, {} as RouterStateSnapshot));
      expect(await firstValueFrom(result instanceof Observable ? result : of(result))).toBeTrue();
      page.destroy(); f.http.verify();
    });
  }
  it('revalidates profile confirmation when only the new password changes', () => {
    setup(); const page=TestBed.createComponent(ProfilePassword); page.detectChanges();
    const controls=page.componentInstance.formGroup.controls;
    page.componentInstance.formGroup.setValue({oldPassword:'old',newPassword:'new',confirm:'new'});
    expect(controls.confirm.valid).toBeTrue();
    controls.newPassword.setValue('different'); expect(controls.confirm.invalid).toBeTrue();
    page.destroy();
  });
});
