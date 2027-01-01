const PREFERS_REDUCED_MOTION =
  typeof window !== 'undefined' &&
  window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;

const BASE_CHART_OPTIONS = {
  responsive: true,
  maintainAspectRatio: false,
  devicePixelRatio:
    typeof window !== 'undefined' ? Math.min(window.devicePixelRatio || 1, 2) : 1,
  animation: PREFERS_REDUCED_MOTION ? (false as const) : { duration: 250 },
};

export const STACKED_BAR_CHART_OPTIONS = {
  ...BASE_CHART_OPTIONS,
  scales: { x: { stacked: true }, y: { stacked: true } },
};

export const LINE_CHART_OPTIONS = {
  ...BASE_CHART_OPTIONS,
};

export const DOUGHNUT_CHART_OPTIONS = {
  ...BASE_CHART_OPTIONS,
  cutout: '62%',
};
