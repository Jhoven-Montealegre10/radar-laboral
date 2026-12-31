import { Component, computed, effect, signal } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';
import { FormsModule } from '@angular/forms';
import { DatePipe, NgTemplateOutlet, registerLocaleData } from '@angular/common';
import esCo from '@angular/common/locales/es-CO';
import pt from '@angular/common/locales/pt';
import fr from '@angular/common/locales/fr';
import it from '@angular/common/locales/it';
import { PLATFORM_LANGUAGES, PlatformLocale, platformLanguage, translate } from './i18n';
import { SearchFiltersComponent, SearchPreferences, describePreferences, emptyPreferences } from './search-filters';
import { RadarIcon } from './radar-icon';

type Status = 'SAVED' | 'SENT' | 'REPLIED' | 'INTERVIEW' | 'OFFER' | 'SELECTED' | 'REJECTED' | 'CLOSED';
type View = 'home' | 'jobs' | 'tracking' | 'profiles' | 'settings' | 'accounts' | 'catalog' | 'observability' | 'job-chat';
type Role = 'SUPER_ADMIN' | 'OPERATIONS' | 'CANDIDATE';
interface Viewer { id: number; username: string; role: Role }
interface Account extends Viewer { enabled: boolean; profiles: number }
interface Incident { id: number; severity: 'INFO' | 'MEDIUM' | 'HIGH'; title: string; action: string;
  occurrences: number; lastSeen: string; delivery: 'SENT' | 'PENDING' | 'DISABLED' | 'BELOW_THRESHOLD' | 'FAILED' }
interface Observability { mailConfigured: boolean; incidents: Incident[] }
interface Overview { users: number; profiles: number; applications: number; vacancies: number }
interface CatalogItem { id: number; title: string; company: string; source: string; active: boolean; upstream_active: boolean; facts: SearchPreferences }
interface AgentSettings { available: boolean; enabled: boolean; fullName: string; email: string; filename: string; mailboxConnected: boolean; accountLimit: number | null }
interface AgentAttempt { id: number; channel: 'EMAIL' | 'FORM'; status: 'SENDING' | 'CONFIRMED' | 'REVIEW' | 'FAILED'; title: string; company: string; started_at: string }
interface ResumeDraft { state: 'NONE' | 'QUEUED' | 'RUNNING' | 'READY' | 'BASE' | 'FAILED'; text: string }
interface Profile { id: number; name: string; roles: string; email: string; cv_name: string; skills: string; linkedin_name: string | null; owner: string | null; preferences: SearchPreferences; ui_locale: PlatformLocale }
interface Vacancy { id: number; title: string; company: string; location: string; description: string; url: string; source: string; skills: string[]; score: number }
interface Application { id: number; vacancy_id: number; status: Status; notes: string; updated_at: string; title: string; company: string; location: string; source: string; url: string }
interface ProfileActivity {
  profileId: number;
  vacancies: Vacancy[];
  applications: Application[];
  daily: DailyRecommendation[];
}
interface ChatProposal { id: string; profileId: number; name?: string; roles?: string; cv?: string }
interface ChatJob { id: number; title: string; company: string; location: string; url: string; description: string; source: string; score: number }
interface ChatReply {
  text: string;
  jobs: ChatJob[];
  applications: { id: number; title: string; company: string; status: Status }[];
  proposal?: ChatProposal;
}
interface ChatTurn { message: string; reply: ChatReply }
interface ChatPreparation { title: string; company: string; text: string }
interface AvailableVacancy extends Vacancy { profileIds: number[] }
interface TrackedApplication extends Application { profileId: number }
interface HistoryEvent { status: Status; notes: string; recorded_at: string }
interface DailyRecommendation { id: number; title: string; company: string; location: string; url: string; source: string; score: number; reviewed_on: string }
interface Options { demo: boolean; linkedin: boolean; discovery: boolean; mail: boolean; registration: boolean; user: Viewer | null }

@Component({
  selector: 'radar-app',
  imports: [FormsModule, DatePipe, NgTemplateOutlet, RadarIcon, SearchFiltersComponent],
  templateUrl: './app.html'
})
class RadarApp {
  readonly nav: { id: View; icon: string; label: string }[] = [
    { id: 'home', icon: 'layout-dashboard', label: 'Resumen' },
    { id: 'job-chat', icon: 'sparkles', label: 'Chat laboral' },
    { id: 'jobs', icon: 'briefcase-business', label: 'Vacantes' },
    { id: 'tracking', icon: 'list-checks', label: 'Postulaciones' },
    { id: 'profiles', icon: 'users-round', label: 'Mis perfiles' },
    { id: 'observability', icon: 'radar', label: 'Observabilidad' },
    { id: 'catalog', icon: 'briefcase-business', label: 'Catálogo público' },
    { id: 'accounts', icon: 'users-round', label: 'Administración' },
    { id: 'settings', icon: 'settings', label: 'Configuración' }
  ];
  readonly labels: Record<Status, string> = {
    SAVED: 'Guardada', SENT: 'Enviada', REPLIED: 'Con respuesta', INTERVIEW: 'Entrevista', OFFER: 'Oferta', SELECTED: 'Seleccionada', REJECTED: 'No seleccionada', CLOSED: 'Cerrada'
  };
  readonly statuses = Object.keys(this.labels) as Status[];
  readonly roleNames: Record<Role, string> = {
    SUPER_ADMIN: 'Superadministrador', OPERATIONS: 'Operador de vacantes', CANDIDATE: 'Candidato'
  };
  readonly roleValues = Object.keys(this.roleNames) as Role[];
  readonly users = signal<Account[]>([]);
  readonly hasMoreUsers = signal(false);
  readonly hasMoreCatalog = signal(false);
  readonly hasMoreProfiles = signal(false);
  readonly hasMoreAttempts = signal(false);
  readonly hasMoreHistory = signal(false);
  readonly activityOffset = signal(0);
  readonly hasMoreActivity = signal(false);
  readonly catalog = signal<CatalogItem[]>([]);
  readonly overview = signal<Overview | null>(null);
  readonly ready = signal(false);
  registering = false;
  readonly registrationLocale = signal<PlatformLocale>('ES');
  readonly platformLanguages = PLATFORM_LANGUAGES;
  get locale() { return this.profile?.ui_locale ?? this.registrationLocale(); }
  get languageTag() { return platformLanguage(this.locale).tag; }
  readonly t = (message: string, values?: Readonly<Record<string, string | number>>) =>
    translate(this.locale, message, values);
  registrationForm = this.emptyRegistration();
  readonly history = signal<HistoryEvent[]>([]);
  readonly activities = signal<ProfileActivity[]>([]);
  readonly searchProfile = signal(0);
  readonly shownActivities = computed(() => this.searchProfile()
    ? this.activities().filter(activity => activity.profileId === this.searchProfile())
    : this.activities().filter(activity => this.profiles().some(profile => profile.id === activity.profileId && profile.owner === this.user?.username)));
  readonly daily = computed(() => this.shownActivities().flatMap(activity =>
    activity.daily.map(job => ({ ...job, profileId: activity.profileId }))));
  readonly applications = computed<TrackedApplication[]>(() => this.shownActivities().flatMap(activity =>
    activity.applications.map(item => ({ ...item, profileId: activity.profileId })))
    .sort((left, right) => Date.parse(right.updated_at) - Date.parse(left.updated_at)));
  readonly vacancies = computed<AvailableVacancy[]>(() => {
    const jobs = new Map<number, { best: Vacancy; matches: { profileId: number; score: number }[] }>();
    for (const activity of this.shownActivities()) {
      for (const job of activity.vacancies) {
        const match = { profileId: activity.profileId, score: job.score };
        const current = jobs.get(job.id);
        if (!current) { jobs.set(job.id, { best: job, matches: [match] }); continue; }
        current.matches.push(match);
        if (job.score > current.best.score) current.best = job;
      }
    }
    return [...jobs.values()].map(({ best, matches }) => ({
      ...best,
      profileIds: matches.filter(match => best.score === 0 || match.score > 0)
        .sort((left, right) => right.score - left.score).map(match => match.profileId)
    })).sort((left, right) => right.score - left.score || right.id - left.id);
  });
  loginForm = { username: '', password: '' };
  accountForm = { id: 0, username: '', password: '', role: 'CANDIDATE' as Role, enabled: true };
  passwordForm = { currentPassword: '', password: '' };

  readonly views = signal<View>('home');
  readonly profiles = signal<Profile[]>([]);
  readonly options = signal<Options>({ demo: false, linkedin: false, discovery: false, mail: false, registration: false, user: null });
  readonly notice = signal('');
  readonly error = signal('');
  readonly busy = signal(false);
  readonly active = signal(0);
  query = '';
  trackingFilter = '';
  menu = false;
  profileMenu = false;
  dialog: 'profile' | 'vacancy' | 'details' | 'track' | 'account' | 'password' | 'agent' | 'resume-draft' | 'catalog-facts' | 'recovery-code' | '' = '';
  detail?: AvailableVacancy;
  detailProfile = 0;
  application?: TrackedApplication;
  recovering = false;
  recoveryForm = { code: '', password: '' };
  readonly recoveryCode = signal('');
  profileForm = { id: 0, ...this.emptyProfile() };
  jobForm = this.emptyJob();
  catalogFacts = { id: 0, title: '', values: emptyPreferences() };
  readonly preferenceSummary = (preferences?: SearchPreferences) => describePreferences(this.locale, preferences);
  trackForm: { status: Status; notes: string } = { status: 'SAVED', notes: '' };

  constructor() {
    effect(() => { document.documentElement.lang = this.languageTag; });
    void this.initialize();
  }

  get user() { return this.options().user; }
  get admin() { return this.user?.role === 'SUPER_ADMIN'; }
  get operator() { return this.admin || this.user?.role === 'OPERATIONS'; }
  get visibleNav() {
    return this.nav.filter(item => ((item.id !== 'accounts' && item.id !== 'observability') || this.admin) && (item.id !== 'catalog' || this.operator));
  }
  get profile() { return this.profiles().find(profile => profile.id === this.active()); }
  get title() { return this.nav.find(item => item.id === this.views())?.label ?? ''; }
  get recommendations() { return this.vacancies().filter(job => job.score > 0); }
  get visibleJobs() {
    const query = this.query.trim().toLowerCase();
    return this.vacancies().filter(job => !query || [job.title, job.company, job.location, ...job.skills]
      .some(value => value.toLowerCase().includes(query)));
  }
  get visibleApplications() {
    return this.applications().filter(item => !this.trackingFilter || item.status === this.trackingFilter);
  }
  get metrics() {
    return [
      { icon: 'target', theme: 'purple', title: 'Vacantes compatibles', value: this.recommendations.length, hint: 'Según los perfiles mostrados', page: 'jobs' as const },
      { icon: 'send', theme: 'blue', title: 'Postulaciones', value: this.applications().filter(item => item.status !== 'SAVED').length, hint: 'Enviadas y en seguimiento', page: 'tracking' as const },
      { icon: 'calendar-days', theme: 'green', title: 'Entrevistas', value: this.applications().filter(item => item.status === 'INTERVIEW').length, hint: 'En proceso', page: 'tracking' as const },
      { icon: 'bookmark', theme: 'amber', title: 'Por postular', value: this.applications().filter(item => item.status === 'SAVED').length, hint: 'Vacantes guardadas', page: 'tracking' as const }
    ];
  }

  private async initialize() {
    await this.run(() => this.loadSession());
    this.ready.set(true);
  }

  private async loadSession() {
    this.options.set(await this.api<Options>('/session'));
    if (!this.user) {
      this.resetWorkspace();
      return;
    }
    await this.loadProfiles();
    const params = new URLSearchParams(location.search);
    const preferred = Number(params.get('profile') || localStorage.getItem('radar-profile-' + this.user.id));
    await this.chooseProfile(this.profiles().some(item => item.id === preferred) ? preferred : this.profiles()[0]?.id || 0);
    const linked = params.get('linkedin');
    if (linked) {
      this.go('profiles');
      if (linked === 'connected') this.notice.set('Cuenta de LinkedIn conectada.');
      else this.error.set(linked === 'cancelled' ? 'Autorización cancelada.' : 'No pudimos conectar LinkedIn.');
      history.replaceState(null, '', '/');
    }
  }

  signIn(demo = false) {
    void this.run(async () => {
      const form = demo ? { username: 'demo', password: 'RadarDemo-2026' } : this.loginForm;
      await this.api('/login', 'POST', new URLSearchParams(form));
      this.loginForm = { username: '', password: '' };
      await this.loadSession();
    });
  }

  toggleRecovery() {
    this.recovering = !this.recovering;
    this.recoveryForm = { code: '', password: '' };
    this.error.set('');
    this.notice.set('');
  }

  recoverAccount() {
    void this.run(async () => {
      const { username } = await this.api<{ username: string }>('/recovery/reset', 'POST', {
        code: this.recoveryForm.code.trim(), password: this.recoveryForm.password
      });
      this.recoveryForm = { code: '', password: '' };
      this.loginForm = { username, password: '' };
      this.recovering = false;
    }, 'Cuenta recuperada. Inicia sesión con tu nueva contraseña.');
  }

  openRecoveryCode() {
    this.error.set('');
    this.recoveryCode.set('');
    this.dialog = 'recovery-code';
  }

  generateRecoveryCode() {
    void this.run(async () => {
      const result = await this.api<{ code: string }>('/account/recovery-code', 'POST');
      if (this.dialog === 'recovery-code') this.recoveryCode.set(result.code);
    });
  }

  private emptyProfile() {
    return { name: '', roles: '', email: '', preferences: emptyPreferences(), uiLocale: 'ES' as PlatformLocale };
  }

  private emptyRegistration() {
    return { username: '', password: '', invitation: '', profile: this.emptyProfile() };
  }

  toggleRegistration() {
    this.registering = !this.registering;
    this.error.set('');
    this.registrationLocale.set(this.registering ? this.registrationForm.profile.uiLocale : 'ES');
  }

  setRegistrationLocale(locale: PlatformLocale) {
    this.registrationForm.profile.uiLocale = locale;
    this.registrationLocale.set(locale);
  }

  register() {
    void this.run(async () => {
      if (!this.registrationForm.profile.name.trim() || !this.registrationForm.profile.roles.trim()) {
        throw new Error('Indica el nombre y los cargos de tu primer perfil.');
      }
      const { username, password } = this.registrationForm;
      await this.api('/register', 'POST', this.registrationForm);
      this.registrationForm = this.emptyRegistration();
      this.registering = false;
      await this.api('/login', 'POST', new URLSearchParams({ username, password }));
      await this.loadSession();
      this.go('profiles');
      this.openRecoveryCode();
    }, 'Cuenta creada. Ya puedes subir tu primera hoja de vida.');
  }

  signOut() {
    void this.run(async () => {
      await this.api('/logout', 'POST');
      await this.loadSession();
    });
  }

  private resetWorkspace() {
    this.registrationLocale.set('ES');
    this.options.update(value => ({ ...value, user: null }));
    this.profiles.set([]);
    this.activities.set([]);
    this.searchProfile.set(0);
    this.recoveryCode.set('');
    this.history.set([]);
    this.resetJobChat();
    this.jobChatProfile.set(0);
    this.users.set([]);
    this.catalog.set([]);
    this.overview.set(null);
    this.observability.set(null);
    this.moreIncidents.set(false);
    this.active.set(0);
    this.views.set('home');
    this.dialog = '';
    this.profileMenu = false;
    this.menu = false;
  }

  private async loadAdmin() {
    const [users, overview] = await Promise.all([
      this.api<Account[]>('/admin/users'), this.api<Overview>('/admin/overview')
    ]);
    this.users.set(users);
    this.hasMoreUsers.set(users.length === 50);
    this.overview.set(overview);
  }

  readonly observability = signal<Observability | null>(null);
  readonly moreIncidents = signal(false);
  readonly incidentSeverity = { INFO: 'Informativa', MEDIUM: 'Media', HIGH: 'Alta' } as const;
  readonly incidentDelivery = {
    SENT: 'Correo enviado', PENDING: 'Correo pendiente', DISABLED: 'Correo deshabilitado',
    BELOW_THRESHOLD: 'Registrada', FAILED: 'Falló el correo'
  } as const;

  refreshObservability(append = false) {
    void this.run(async () => {
      const previous = append ? this.observability()?.incidents ?? [] : [];
      const data = await this.api<Observability>(`/admin/observability?limit=25&offset=${previous.length}`);
      if (!this.admin) return;
      this.observability.set({ ...data, incidents: [...previous, ...data.incidents] });
      this.moreIncidents.set(data.incidents.length === 25);
    });
  }

  sendObservabilityTest() {
    void this.run(async () => {
      await this.api('/admin/observability/test', 'POST');
      const data = await this.api<Observability>('/admin/observability?limit=25');
      if (!this.admin) return;
      this.observability.set(data);
      this.moreIncidents.set(data.incidents.length === 25);
    }, 'Alerta de prueba registrada.');
  }

  private async loadCatalog() {
    const rows = await this.api<CatalogItem[]>('/catalog');
    this.catalog.set(rows);
    this.hasMoreCatalog.set(rows.length === 50);
  }

  moreUsers() {
    void this.run(async () => {
      const rows = await this.api<Account[]>(`/admin/users?offset=${this.users().length}`);
      this.users.update(previous => [...previous, ...rows]);
      this.hasMoreUsers.set(rows.length === 50);
    });
  }

  moreCatalog() {
    void this.run(async () => {
      const rows = await this.api<CatalogItem[]>(`/catalog?offset=${this.catalog().length}`);
      this.catalog.update(previous => [...previous, ...rows]);
      this.hasMoreCatalog.set(rows.length === 50);
    });
  }

  openAccount(user?: Account) {
    this.error.set('');
    this.accountForm = user ? { id: user.id, username: user.username, password: '', role: user.role, enabled: user.enabled }
        : { id: 0, username: '', password: '', role: 'CANDIDATE', enabled: true };
    this.dialog = 'account';
  }

  saveAccount() {
    void this.run(async () => {
      const { id, username, password, role, enabled } = this.accountForm;
      if (id) await this.api('/admin/users/' + id, 'PATCH', { role, enabled, password: password || null });
      else await this.api('/admin/users', 'POST', { username, password, role });
      this.accountForm.password = '';
      await this.loadAdmin();
      this.dialog = '';
    }, 'Usuario guardado.');
  }

  openPassword() {
    this.error.set('');
    this.passwordForm = { currentPassword: '', password: '' };
    this.dialog = 'password';
  }

  updatePassword() {
    void this.run(async () => {
      await this.api('/account/password', 'PATCH', this.passwordForm);
      this.passwordForm = { currentPassword: '', password: '' };
      await this.loadSession();
    }, 'Contraseña actualizada. Vuelve a iniciar sesión.');
  }

  moderate(item: CatalogItem) {
    void this.run(async () => {
      await this.api('/catalog/' + item.id, 'PATCH', { active: !item.active });
      await Promise.all([this.loadCatalog(), this.loadActivity()]);
    }, item.active ? 'Vacante oculta del catálogo.' : 'Visibilidad de la vacante actualizada.');
  }

  private async api<T>(path: string, method = 'GET', data?: unknown): Promise<T> {
    const headers = new Headers();
    const token = document.cookie.split('; ').find(value => value.startsWith('XSRF-TOKEN='))?.slice(11);
    if (token) headers.set('X-XSRF-TOKEN', decodeURIComponent(token));
    const form = data instanceof FormData || data instanceof URLSearchParams;
    if (data !== undefined && !form) headers.set('Content-Type', 'application/json');
    const response = await fetch('/api' + path, {
      method, headers, body: form ? data : data === undefined ? undefined : JSON.stringify(data)
    });
    if (response.status === 401) {
      if (path === '/login') throw new Error('Usuario o contraseña incorrectos.');
      this.resetWorkspace();
      if (path !== '/session') await this.api<Options>('/session').then(options => this.options.set(options)).catch(() => {});
      throw new Error('Tu sesión terminó. Vuelve a iniciar sesión.');
    }
    if (!response.ok) {
      const payload = await response.json().catch(() => null);
      const message = payload?.message;
      if (typeof message === 'string' && (message === 'Revisa los campos.' || message.startsWith('Revisa el campo '))) {
        throw new Error(this.locale === 'ES' ? message : 'Revisa los datos del formulario.');
      }
      throw new Error(typeof message === 'string' ? message : 'No se pudo completar la operación.');
    }
    const body = await response.text();
    return body ? JSON.parse(body) as T : undefined as T;
  }

  private async run(action: () => Promise<void>, success?: string) {
    this.error.set('');
    this.notice.set('');
    this.busy.set(true);
    try {
      await action();
      if (success) this.notice.set(success);
    } catch (error) {
      this.error.set(error instanceof Error ? error.message : 'Ocurrió un error.');
    } finally {
      this.busy.set(false);
    }
  }

  private async loadProfiles() {
    const rows = await this.api<Profile[]>('/profiles');
    this.profiles.set(rows);
    this.hasMoreProfiles.set(rows.length === 50);
  }

  moreProfiles() {
    void this.run(async () => {
      const rows = await this.api<Profile[]>(`/profiles?offset=${this.profiles().length}`);
      this.profiles.update(previous => [...previous, ...rows]);
      this.hasMoreProfiles.set(rows.length === 50);
      await this.loadActivity();
    });
  }

  moreActivity() {
    void this.run(() => this.loadActivity(this.active(), this.activityOffset() + 25));
  }

  private async loadActivity(id = this.active(), offset = 0) {
    const user = this.user;
    if (!user) return;
    const profile = this.profiles().find(item => item.id === id);
    const owned = this.profiles().filter(item => item.owner === user.username);
    const profileOffsets = owned.length ? Array.from({length: Math.ceil(owned.length / 10)}, (_, page) => page * 10) : [0];
    const batches = await Promise.all(profileOffsets.map(profileOffset => this.api<ProfileActivity[]>(
      `/workspace/activity?profileLimit=10&profileOffset=${profileOffset}&limit=25&offset=${offset}`
    )));
    let activities = batches.flat();
    if (profile && profile.owner !== user.username && this.admin) {
      const [vacancies, applications, daily] = await Promise.all([
        this.api<Vacancy[]>(`/profiles/${id}/matches?limit=25&offset=${offset}`),
        this.api<Application[]>(`/profiles/${id}/applications?limit=25&offset=${offset}`),
        offset === 0 ? this.api<DailyRecommendation[]>(`/profiles/${id}/daily-recommendations`) : []
      ]);
      activities = [...activities, { profileId: id, vacancies, applications, daily }];
    }
    if (this.user?.id !== user.id) return;
    this.activityOffset.set(offset);
    this.hasMoreActivity.set(activities.some(item => item.vacancies.length === 25 || item.applications.length === 25));
    if (offset === 0) this.activities.set(activities);
    else this.activities.update(previous => previous.map(item => {
      const more = activities.find(activity => activity.profileId === item.profileId);
      if (!more) return item;
      return {
        ...item,
        vacancies: [...item.vacancies, ...more.vacancies.filter(job => !item.vacancies.some(old => old.id === job.id))],
        applications: [...item.applications, ...more.applications.filter(app => !item.applications.some(old => old.id === app.id))]
      };
    }));
  }

  get availableSearchProfiles() {
    return this.profiles().filter(item => item.owner === this.user?.username || item.id === this.active());
  }

  profileName(id: number) {
    return this.profiles().find(item => item.id === id)?.name ?? '';
  }

  jobProfiles(job: AvailableVacancy) { return job.profileIds.map(id => this.profileName(id)).join(' · '); }

  private async chooseProfile(id: number) {
    this.active.set(id);
    this.profileMenu = false;
    this.query = '';
    this.trackingFilter = '';
    const chosen = this.profiles().find(item => item.id === id);
    if (chosen?.owner !== this.user?.username && id) this.searchProfile.set(id);
    else if (this.searchProfile() && !this.availableSearchProfiles.some(item => item.id === this.searchProfile())) this.searchProfile.set(0);
    this.history.set([]);
    if (id && this.user) localStorage.setItem('radar-profile-' + this.user.id, String(id));
    await this.loadActivity(id);
  }

  select(id: number) { void this.run(() => this.chooseProfile(id)); }

  go(page: View) {
    if (!this.visibleNav.some(item => item.id === page)) return;
    this.views.set(page);
    if (page === 'job-chat' && !this.jobChatProfiles.some(item => item.id === this.jobChatProfile())) {
      const current = this.jobChatProfiles.find(item => item.id === this.active()) ?? this.jobChatProfiles[0];
      if (current) this.chooseJobChatProfile(current.id);
    }
    if (page === 'accounts') void this.run(() => this.loadAdmin());
    if (page === 'observability') this.refreshObservability();
    if (page === 'catalog') void this.run(() => this.loadCatalog());
    this.menu = false;
    this.profileMenu = false;
  }

  readonly jobChatProfile = signal(0);
  readonly jobChatTurns = signal<ChatTurn[]>([]);
  readonly jobChatProposal = signal<ChatProposal | null>(null);
  readonly jobChatPreparation = signal<ChatPreparation | null>(null);
  jobChatMessage = '';

  get jobChatProfiles() { return this.profiles().filter(item => item.owner === this.user?.username); }

  private resetJobChat() {
    this.jobChatMessage = '';
    this.jobChatTurns.set([]);
    this.jobChatProposal.set(null);
    this.jobChatPreparation.set(null);
  }

  chooseJobChatProfile(id: number) {
    if (!this.jobChatProfiles.some(item => item.id === id)) return;
    this.resetJobChat();
    this.jobChatProfile.set(id);
    this.askJobChat('');
  }

  askJobChat(message = this.jobChatMessage) {
    const profileId = this.jobChatProfile();
    if (this.busy() || !profileId) return;
    const text = message.trim();
    void this.run(async () => {
      const reply = await this.api<ChatReply>('/job-chat', 'POST', { profileId, message: text });
      if (this.jobChatProfile() !== profileId || !this.user) return;
      this.jobChatMessage = '';
      const { proposal, ...conversation } = reply;
      this.jobChatTurns.update(turns => [...turns.slice(-11), { message: text, reply: conversation }]);
      this.jobChatProposal.set(proposal ?? null);
    });
  }

  confirmJobChat() {
    const proposal = this.jobChatProposal();
    if (!proposal || this.busy()) return;
    void this.run(async () => {
      await this.api('/job-chat/confirm', 'POST', { id: proposal.id });
      this.jobChatProposal.set(null);
      await this.loadProfiles();
      await this.loadActivity();
    }, 'Cambios del chat guardados.');
  }

  discardJobChat() {
    const proposal = this.jobChatProposal();
    if (!proposal || this.busy()) return;
    void this.run(async () => {
      await this.api(`/job-chat/proposal/${proposal.id}`, 'DELETE');
      this.jobChatProposal.set(null);
    });
  }

  prepareChatApplication(job: ChatJob) {
    const profileId = this.jobChatProfile();
    if (!profileId || this.busy()) return;
    void this.run(async () => {
      const preparation = await this.api<ChatPreparation>('/job-chat/application', 'POST', { profileId, vacancyId: job.id });
      if (this.jobChatProfile() === profileId && this.user) this.jobChatPreparation.set(preparation);
    });
  }

  showChatJob(job: ChatJob) {
    const profileId = this.jobChatProfile();
    if (profileId) this.show({ ...job, skills: [], profileIds: [profileId] });
  }

  readonly agent = signal<AgentSettings | null>(null);
  readonly agentAttempts = signal<AgentAttempt[]>([]);
  readonly attemptLabels = {
    SENDING: 'En proceso', CONFIRMED: 'Envío confirmado', REVIEW: 'Revisar entrega', FAILED: 'No enviado'
  };
  agentForm = { profile: 0, name: '', email: '', file: undefined as File | undefined, consent: false };

  openAgent(profile: Profile) {
    this.agent.set(null);
    this.agentAttempts.set([]);
    this.agentForm = { profile: profile.id, name: '', email: '', file: undefined, consent: false };
    this.dialog = 'agent';
    void this.run(() => this.loadAgent(profile.id));
  }

  private async loadAgent(id: number) {
    const [settings, attempts] = await Promise.all([
      this.api<AgentSettings>(`/profiles/${id}/agent`),
      this.api<AgentAttempt[]>(`/profiles/${id}/agent/attempts`)
    ]);
    if (this.dialog !== 'agent' || this.agentForm.profile !== id) return;
    this.agentForm = { profile: id, name: settings.fullName, email: settings.email, file: undefined, consent: false };
    this.agent.set(settings);
    this.agentAttempts.set(attempts);
    this.hasMoreAttempts.set(attempts.length === 50);
  }

  moreAttempts() {
    void this.run(async () => {
      const rows = await this.api<AgentAttempt[]>(`/profiles/${this.agentForm.profile}/agent/attempts?offset=${this.agentAttempts().length}`);
      this.agentAttempts.update(previous => [...previous, ...rows]);
      this.hasMoreAttempts.set(rows.length === 50);
    });
  }

  chooseAgentFile(event: Event) {
    this.agentForm.file = (event.target as HTMLInputElement).files?.[0];
  }

  saveAgent() {
    const { profile, name, email, file, consent } = this.agentForm;
    if (!file || !consent) return;
    const data = new FormData();
    data.append('fullName', name);
    data.append('email', email);
    data.append('file', file);
    data.append('consent', String(consent));
    void this.run(async () => {
      await this.api(`/profiles/${profile}/agent`, 'POST', data);
      await this.loadProfiles();
      await this.loadAgent(profile);
    }, 'Postulación automática habilitada.');
  }

  disableAgent() {
    const profile = this.agentForm.profile;
    void this.run(async () => {
      await this.api(`/profiles/${profile}/agent`, 'DELETE');
      await this.loadAgent(profile);
    }, 'Agente desactivado y archivo para envíos eliminado.');
  }

  readonly resumeDraft = signal<ResumeDraft | null>(null);
  draftProfile = 0;
  private draftRead = 0;

  openResumeDraft(id: number) {
    this.error.set('');
    this.notice.set('');
    this.resumeDraft.set(null);
    this.draftProfile = id;
    this.dialog = 'resume-draft';
    void this.readResumeDraft(id, ++this.draftRead);
  }

  private async readResumeDraft(id: number, request: number) {
    try {
      const draft = await this.api<ResumeDraft>(`/profiles/${id}/resume/draft`);
      if (this.dialog !== 'resume-draft' || this.draftRead !== request) return;
      this.resumeDraft.set(draft);
      if (draft.state === 'QUEUED' || draft.state === 'RUNNING') {
        setTimeout(() => {
          if (this.dialog === 'resume-draft' && this.draftRead === request) {
            void this.readResumeDraft(id, request);
          }
        }, 3000);
      }
    } catch (error) {
      if (this.dialog === 'resume-draft' && this.draftRead === request) {
        this.error.set(error instanceof Error ? error.message : 'No se pudo cargar el borrador.');
      }
    }
  }

  downloadResumeDraft() {
    const draft = this.resumeDraft();
    if (!draft?.text) return;
    const url = URL.createObjectURL(new Blob([draft.text], { type: 'text/plain;charset=utf-8' }));
    const link = document.createElement('a');
    link.href = url;
    link.download = 'hoja-de-vida-ats.txt';
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }

  editCatalogFacts(item: CatalogItem) {
    this.catalogFacts = { id: item.id, title: item.title, values: this.copyPreferences(item.facts) };
    this.error.set('');
    this.dialog = 'catalog-facts';
  }

  saveCatalogFacts() {
    void this.run(async () => {
      await this.api(`/catalog/${this.catalogFacts.id}/facts`, 'PUT', this.catalogFacts.values);
      await Promise.all([this.loadCatalog(), this.loadActivity()]);
      this.dialog = '';
    }, 'Datos de la vacante actualizados.');
  }

  private copyPreferences(preferences?: SearchPreferences): SearchPreferences {
    return preferences ? { ...structuredClone(preferences), currency: preferences.currency ?? 'COP' } : emptyPreferences();
  }

  configureDraftProfile() {
    const profile = this.profiles().find(item => item.id === this.draftProfile);
    if (profile) this.openProfile(profile);
  }

  openProfile(profile?: Profile) {
    this.profileForm = profile
      ? { id: profile.id, name: profile.name, roles: profile.roles, email: profile.email, preferences: this.copyPreferences(profile.preferences), uiLocale: profile.ui_locale ?? 'ES' }
      : { id: 0, ...this.emptyProfile(), uiLocale: this.locale };
    this.error.set('');
    this.dialog = 'profile';
  }

  saveProfile() {
    void this.run(async () => {
      const { id, ...form } = this.profileForm;
      const created = id ? await this.api<void>(`/profiles/${id}`, 'PUT', form)
        : await this.api<{ id: number }>('/profiles', 'POST', form);
      await this.loadProfiles();
      await this.chooseProfile(id || created?.id || 0);
      this.dialog = '';
      this.go('profiles');
    }, 'Perfil guardado.');
  }

  createFromResume(event: Event) {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    if (!file) return;
    input.value = '';
    const data = new FormData();
    data.append('file', file);
    data.append('uiLocale', this.locale);
    void this.run(async () => {
      const { id } = await this.api<{ id: number }>('/profiles/from-resume', 'POST', data);
      await this.loadProfiles();
      await this.chooseProfile(id);
      this.go('profiles');
      this.openResumeDraft(id);
    });
  }

  upload(event: Event, id: number) {
    const input = event.target as HTMLInputElement;
    const file = input.files?.[0];
    if (!file) return;
    const data = new FormData();
    data.append('file', file);
    input.value = '';
    void this.run(async () => {
      const result = await this.api<{ skills: string[] }>(`/profiles/${id}/resume`, 'POST', data);
      await this.loadProfiles();
      await this.loadActivity();
      if (this.profiles().find(profile => profile.id === id)?.owner === this.user?.username) {
        this.openResumeDraft(id);
      } else {
        this.notice.set(result.skills.length ? this.t('Detectamos {count} habilidades.', { count: result.skills.length })
          : 'Archivo analizado. No se detectaron habilidades del catálogo.');
      }
    });
  }

  removeResume(id: number) {
    void this.run(async () => {
      await this.api(`/profiles/${id}/resume`, 'DELETE');
      await this.loadProfiles();
      await this.loadActivity();
    }, 'Análisis eliminado.');
  }

  connect(id: number) {
    void this.run(async () => {
      const { url } = await this.api<{ url: string }>(`/linkedin/profiles/${id}`, 'POST');
      location.assign(url);
    });
  }

  disconnect(id: number) {
    void this.run(async () => {
      await this.api(`/linkedin/profiles/${id}`, 'DELETE');
      await this.loadProfiles();
    }, 'Cuenta desvinculada.');
  }

  openVacancy() { this.jobForm = this.emptyJob(); this.dialog = 'vacancy'; }

  private emptyJob() { return { title: '', company: '', location: '', url: '', description: '', facts: emptyPreferences() }; }

  importJob() {
    void this.run(async () => {
      await this.api('/vacancies', 'POST', this.jobForm);
      await this.loadActivity();
      this.dialog = '';
      this.go('jobs');
    }, 'Vacante agregada.');
  }

  refreshJobs() {
    void this.run(async () => {
      const { updated } = await this.api<{ updated: number }>('/vacancies/refresh', 'POST');
      await this.loadActivity();
      if (this.views() === 'catalog') await this.loadCatalog();
      this.notice.set(this.t('Se actualizaron {count} vacantes.', { count: updated }));
    });
  }

  show(job: AvailableVacancy) {
    this.detail = job;
    this.detailProfile = job.profileIds[0] ?? 0;
    this.dialog = 'details';
  }

  saveJob(job: AvailableVacancy) {
    if (job.profileIds.length === 1) this.track(job, 'SAVED', job.profileIds[0]);
    else this.show(job);
  }

  searchLink(source: 'linkedin' | 'indeed' | 'google' | 'elempleo' = 'linkedin') {
    const keywords = this.profile?.roles.split(',')[0]?.trim() || this.profile?.skills.split(',')[0]?.trim() || '';
    const query = encodeURIComponent(keywords);
    const links = {
      linkedin: 'https://www.linkedin.com/jobs/search/?keywords=' + query,
      indeed: 'https://co.indeed.com/jobs?q=' + query,
      google: 'https://www.google.com/search?q=' + encodeURIComponent('vacantes ' + keywords),
      elempleo: 'https://www.elempleo.com/co/ofertas-empleo/'
    };
    return links[source];
  }

  tracked(id: number, profile: number) {
    return this.activities().find(activity => activity.profileId === profile)?.applications.find(item => item.vacancy_id === id);
  }

  applied(id: number) {
    return this.activities().filter(activity => this.profiles().some(profile =>
      profile.id === activity.profileId && profile.owner === this.user?.username))
      .some(activity => activity.applications.some(item => item.vacancy_id === id && item.status !== 'SAVED'));
  }

  track(job: AvailableVacancy, status: Status, profile: number) {
    if (!job.profileIds.includes(profile) || (status === 'SENT' && this.applied(job.id))) return;
    void this.run(async () => {
      const prior = this.tracked(job.id, profile);
      if (prior && status === 'SENT' && prior.status === 'SAVED') {
        await this.api(`/profiles/${profile}/applications/${prior.id}`, 'PATCH', { status, notes: prior.notes });
      } else if (!prior) {
        await this.api(`/profiles/${profile}/applications`, 'POST', { vacancyId: job.id, status });
      }
      await this.loadActivity();
      this.dialog = '';
    }, status === 'SENT' ? 'Postulación registrada.' : 'Vacante guardada.');
  }

  editTracking(item: TrackedApplication) {
    this.application = item;
    this.trackForm = { status: item.status, notes: item.notes };
    this.history.set([]);
    this.hasMoreHistory.set(false);
    this.dialog = 'track';
    void this.run(async () => {
      const rows = await this.api<HistoryEvent[]>(`/profiles/${item.profileId}/applications/${item.id}/history`);
      this.history.set(rows);
      this.hasMoreHistory.set(rows.length === 50);
    });
  }

  moreHistory() {
    const item = this.application;
    if (!item) return;
    void this.run(async () => {
      const rows = await this.api<HistoryEvent[]>(`/profiles/${item.profileId}/applications/${item.id}/history?offset=${this.history().length}`);
      this.history.update(previous => [...previous, ...rows]);
      this.hasMoreHistory.set(rows.length === 50);
    });
  }

  saveTracking() {
    const application = this.application;
    if (!application) return;
    void this.run(async () => {
      await this.api(`/profiles/${application.profileId}/applications/${application.id}`, 'PATCH', this.trackForm);
      await this.loadActivity();
      this.dialog = '';
    }, 'Seguimiento actualizado.');
  }
}

for (const localeData of [esCo, pt, fr, it]) registerLocaleData(localeData);
bootstrapApplication(RadarApp);
