import { Component, Input } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { PlatformLocale, platformLanguage, translate } from './i18n';

export interface SearchPreferences {
  salaryMin: number | null;
  salaryMax: number | null;
  currency: 'COP' | 'USD' | 'EUR' | null;
  contracts: string[];
  schedules: string[];
  languages: string[];
  markets: string[];
}

export function emptyPreferences(): SearchPreferences {
  return { salaryMin: null, salaryMax: null, currency: 'COP', contracts: [], schedules: [], languages: [], markets: [] };
}

const OPTIONS = [
  { key: 'contracts', title: 'Tipo de contrato', options: [
    ['SERVICES', 'Prestación de servicios'], ['PERMANENT', 'Indefinido'], ['PROJECT', 'Obra o labor'], ['FIXED_TERM', 'Término fijo']
  ] },
  { key: 'schedules', title: 'Modalidad o jornada', options: [
    ['REMOTE', 'Remoto'], ['HYBRID', 'Híbrido'], ['ONSITE', 'Presencial'], ['HOURLY', 'Por horas']
  ] },
  { key: 'languages', title: 'Idioma de trabajo', options: [['SPANISH', 'Español'], ['ENGLISH', 'Inglés']] },
  { key: 'markets', title: 'Países o regiones', options: [
    ['WORLD', 'Todo el mundo'], ['LATAM', 'Latinoamérica'], ['CO', 'Colombia'], ['US', 'Estados Unidos'],
    ['ES', 'España'], ['MX', 'México'], ['AR', 'Argentina'], ['CL', 'Chile'], ['PE', 'Perú'], ['BR', 'Brasil'], ['OTHER', 'Otro país']
  ] }
] as const;

type Group = typeof OPTIONS[number]['key'];

export function describePreferences(locale: PlatformLocale, prefs?: SearchPreferences): string {
  if (!prefs) return '';
  const labels: string[] = OPTIONS.flatMap(group => group.options.filter(([id]) => prefs[group.key].includes(id)).map(([, text]) => translate(locale, text)));
  if (prefs.salaryMin !== null && prefs.salaryMax !== null && prefs.currency) {
    const format = new Intl.NumberFormat(platformLanguage(locale).tag);
    labels.unshift(translate(locale, '{range}/mes', {
      range: `${format.format(prefs.salaryMin)}–${format.format(prefs.salaryMax)} ${prefs.currency}`
    }));
  }
  return labels.join(' · ');
}

@Component({
  selector: 'radar-search-filters',
  imports: [FormsModule],
  template: `
    <section class="search-preferences">
      <h3>{{ facts ? t('Datos confirmados de la oferta') : t('Preferencias de búsqueda') }}</h3>
      <p>{{ facts ? t('Registra únicamente los datos que publica la empresa.') : t('Puedes marcar varias opciones. Un grupo vacío no limita la búsqueda.') }}</p>
      <fieldset>
        <legend>{{ facts ? t('Salario mensual publicado') : t('Aspiración salarial mensual') }}</legend>
        <div class="salary-fields">
          <label>{{ t('Desde') }} <input type="number" min="1" max="1000000000" step="1" [(ngModel)]="value.salaryMin" [ngModelOptions]="{standalone:true}"></label>
          <label>{{ t('Hasta') }} <input type="number" min="1" max="1000000000" step="1" [(ngModel)]="value.salaryMax" [ngModelOptions]="{standalone:true}"></label>
          <label>{{ t('Moneda') }} <select [attr.aria-label]="t('Moneda')" [(ngModel)]="value.currency" [ngModelOptions]="{standalone:true}"><option value="COP">COP</option><option value="USD">USD</option><option value="EUR">EUR</option></select></label>
        </div>
      </fieldset>
      @for (group of groups; track group.key) {
        <fieldset>
          <legend>{{ t(group.title) }}</legend>
          <div class="preference-options">
            @for (option of group.options; track option[0]) {
              <label class="filter-option"><input type="checkbox" [checked]="value[group.key].includes(option[0])"
                  (change)="toggle(group.key, option[0], $event)"> {{ t(option[1]) }}</label>
            }
          </div>
        </fieldset>
      }
    </section>
  `
})
export class SearchFiltersComponent {
  @Input({ required: true }) value!: SearchPreferences;
  @Input() facts = false;
  @Input({ required: true }) locale!: PlatformLocale;
  readonly t = (message: string) => translate(this.locale, message);
  readonly groups = OPTIONS;

  toggle(group: Group, option: string, event: Event) {
    const checked = (event.target as HTMLInputElement).checked;
    if (!checked) {
      this.value[group] = this.value[group].filter(current => current !== option);
    } else if (group === 'markets' && option === 'WORLD') {
      this.value.markets = ['WORLD'];
    } else {
      this.value[group] = [...this.value[group].filter(current => group !== 'markets' || current !== 'WORLD'), option];
    }
  }
}
