// Options of the wizardConfigurations table
export type TWizardOption = 'launcher' | 'default' | 'kiosk_native' | 'kiosk_web';

export type TOnboardingState = {
  // The user has no devices and didn't refuse the wizard: it is opened at login
  required: boolean;
  // Community edition: the kiosk mode is offered as a Premium feature
  community: boolean;
  // Ids of the configurations the options set up; an option without a configuration is missing
  configurations: Partial<Record<TWizardOption, number>>;
};
