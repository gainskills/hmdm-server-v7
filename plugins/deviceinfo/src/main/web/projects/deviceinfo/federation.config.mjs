import { withNativeFederation, fromPackageJson } from '@angular-architects/native-federation/config';

export default withNativeFederation({
  name: 'deviceinfo',
  exposes: {
    './routes': './projects/deviceinfo/src/app/app.routes.ts',
  },
  shared: fromPackageJson()
    .patch(['@angular/animations', '@angular/common', '@angular/core', '@angular/forms', '@angular/platform-browser', '@angular/router'], { includeSecondaries: { keepAll: true } })
    .patch(['hmdm-ui-kit'], { singleton: true, requiredVersion: '0.0.1' }),
  skip: ['rxjs/ajax', 'rxjs/fetch', 'rxjs/testing', 'rxjs/webSocket'],
  features: { denseExternals: true },
});
