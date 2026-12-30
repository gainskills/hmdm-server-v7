import { TWizardKioskType, TWizardScenario } from '../services/enrollment-wizard.service';

// Contact form of the vendor's site; "q" pre-fills the message.
// The trailing slash is required: the site's redirect to it removes line breaks from the message
export const ONBOARDING_CONTACT_URL = 'https://h-mdm.com/contact-us/';

// Web kiosk: the Kiosk Browser app shows the page set in its start_url application setting
export const KIOSK_BROWSER_PKG = 'com.hmdm.kiosk';
export const KIOSK_BROWSER_START_URL = 'start_url';

// Messages to the vendor's team are not translated; the user can edit them before sending
export const PREMIUM_REQUEST_MESSAGE = 'I would like to request a free trial of the Premium package.';

export function buildHelpMessage(scenario: TWizardScenario | null, kioskType: TWizardKioskType): string {
  const kiosk = kioskType === 'web' ? 'web application' : 'native Android application';
  const mode =
    scenario === 'kiosk'
      ? `Kiosk mode - ${kiosk}`
      : scenario === 'launcher'
        ? 'Limited desktop'
        : 'Background mode';
  return `${mode}\nI cannot enroll the device.\nDevice model: `;
}
