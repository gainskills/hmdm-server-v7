import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { AuditFacadeService } from './audit-facade.service';
import { AuditService } from './audit.service';

it('cancels stale audit queries and allows retry after a rejected search', () => {
  TestBed.configureTestingModule({
    providers: [provideHttpClient(), provideHttpClientTesting(), AuditService, AuditFacadeService],
  });
  const http = TestBed.inject(HttpTestingController);
  const audit = TestBed.inject(AuditFacadeService);
  const url = 'rest/private/plugin-audit/search';
  audit.initialize();
  const first = http.expectOne(url);
  audit.setUserFilter('field');
  expect(first.cancelled).toBeTrue();
  http.expectOne(url).flush({ status: 'ERROR' });
  audit.search();
  http.expectOne(url).flush({ status: 'OK', data: { items: [{ id: 1 }], totalItemsCount: 1 } });
  expect(audit.totalItems()).toBe(1);
  http.verify();
});
