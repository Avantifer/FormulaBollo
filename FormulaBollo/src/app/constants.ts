import { prefersReducedMotion } from '../shared/helpers/reduced-motion';
import { readCssToken } from '../shared/helpers/css-token';

// Errors
export const ERROR_TEAM_FETCH: string = "No se pudo obtener los equipos correctamente";
export const ERROR_RESULT_FETCH: string = "No se ha podido recoger los resultados";
export const ERROR_RACE_FETCH: string = "No se ha podido recoger la carrera correctamente";
export const ERROR_DRIVER_FETCH: string = "No se pudo obtener los puntos de los pilotos correctamente";
export const ERROR_CONFIGURATION_FETCH: string = "No se pudo obtener las configuraciones correctamente";
export const ERROR_PENALTY_FETCH: string = "No se han podido recoger las penalización";
export const ERROR_PRICE_FETCH: string = "Al parecer hubo problemas al recoger los precios";
export const ERROR_PENALTIES_FETCH: string = "No se ha podido recoger las penalizaciones correctamente";
export const ERROR_DRIVER_INFO_FETCH: string = "No se ha podido recoger la información del piloto correctamente";
export const ERROR_TEAM_INFO_FETCH: string = "No se ha podido recoger la información del equipo correctamente";
export const ERROR_FANTASY_POINTS: string = "No se ha podido recoger los puntos del fantasy";
export const ERROR_DRIVER_NAME_NOT_FOUND: string = "No hay ningún piloto con ese nombre";
export const ERROR_TEAM_NAME_NOT_FOUND: string = "No hay ningún equipo con ese nombre";
export const ERROR_CHANGE_PASSWORD: string = "No se pudo cambiar la contraseña.";

// Warnings
export const WARNING_NO_ADMIN: string = "No tienes permisos de administrador";
export const WARNING_NO_LOGIN: string = "Debes de haber iniciado sesión para acceder a esta página";
export const WARNING_MONEY_NEGATIVE: string = "No puedes tener dinero en negativo";
export const WARNING_ELECTION_NOT_COMPLETED: string = "Tienes que rellenar tu equipo entero";
export const WARNING_FANTASY_SAVE_LATE: string = "Demasiado tarde para guardar el equipo, el plazo son 12 horas antes de la carrera";

// CHARTS
export function colorsMappings(): { [key: string]: string } {
  const styles = getComputedStyle(document.documentElement);
  const brands: { [key: string]: string } = Object.create(null);
  for (const team of readCssToken('team-names', styles).split(',').map(name => name.trim()).filter(Boolean)) {
    brands[team.replaceAll('_', ' ')] = readCssToken('team-' + team, styles);
  }
  return brands;
}

// Match the 60% brand / 40% black panel marks in teamsColors.scss.
export function teamMarkColors(isDarkMode: boolean): { [key: string]: string } {
  const brands = colorsMappings();
  if (!isDarkMode) {
    for (const [team, color] of Object.entries(brands)) {
      brands[team] = '#' + [1, 3, 5].map(offset => Math.round(parseInt(color.slice(offset, offset + 2), 16) * 0.6)
        .toString(16).padStart(2, '0')).join('');
    }
  }
  return brands;
}

const CHART_LABEL_COLORS = { light: '#4A525C', dark: '#C3C8CF' };
const CHART_GRID_COLORS = { light: '#DEE1E5', dark: '#2F353D' };

export function chartLabelColor(isDarkMode: boolean): string {
  return isDarkMode ? CHART_LABEL_COLORS.dark : CHART_LABEL_COLORS.light;
}

export function chartGridColor(isDarkMode: boolean): string {
  return isDarkMode ? CHART_GRID_COLORS.dark : CHART_GRID_COLORS.light;
}

export function getBarMobileChartOptions(isDarkMode: boolean): any {
  return {
    indexAxis: 'y',
    responsive: true,
    locale: 'es-ES',
    maintainAspectRatio: false,
    aspectRatio: 0.8,
    plugins: {
      datalabels: {
        display: false
      },
      legend: {
        display: false
      }
    },
    scales: {
      x: {
        grid: {
          color: chartGridColor(isDarkMode)
        },
        ticks: {
          color: chartLabelColor(isDarkMode),
          font: {
            size: 12,
            weight: '500'
          }
        }
      },
      y: {
        grid: {
          display: false
        },
        ticks: {
          color: chartLabelColor(isDarkMode),
          font: {
            size: 12,
            weight: '500'
          }
        }
      }
    }
  }
};

export function getPieChartOptions(isDarkMode: boolean): any {
  return {
    responsive: true,
    aspectRatio: 0.9,
    locale: 'es-ES',
    maintainAspectRatio: false,
    plugins: {
      datalabels: {
        display: false
      },
      legend: {
        position: 'right',
        labels: {
          color: chartLabelColor(isDarkMode)
        }
      },
    },
  }
};

export function getLineChartOptions(isDarkMode: boolean, displayLegend: boolean = true): any {
  return {
    animation: prefersReducedMotion() ? false : undefined,
    responsive: true,
    locale: 'es-ES',
    maintainAspectRatio: false,
    plugins: {
      datalabels: {
        display: false
      },
      legend: {
        display: displayLegend,
        position: 'top',
        labels: {
          color: chartLabelColor(isDarkMode),
          usePointStyle: true,
          boxWidth: 10,
          padding: 20
        }
      },
      tooltip: {
        mode: 'index',
        intersect: false
      },
    },
    scales: {
      x: {
        ticks: {
          color: chartLabelColor(isDarkMode)
        },
        grid: {
          color: chartGridColor(isDarkMode)
        }
      },
      y: {
        beginAtZero: true,
        ticks: {
          color: chartLabelColor(isDarkMode)
        },
        grid: {
          color: chartGridColor(isDarkMode)
        }
      }
    }
  }
};
