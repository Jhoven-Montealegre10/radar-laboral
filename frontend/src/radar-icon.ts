import { Component, computed, input } from '@angular/core';

const icons = new Set(["radar","layout-dashboard","briefcase-business","users-round","settings","chevron-down","arrow-up-right","search","plus","target","send","calendar-days","bookmark","map-pin","sparkles","file-text","upload","x","external-link","refresh-cw","linkedin","mail","code-xml","network","check","menu","chevron-right","list-checks"]);

@Component({
  selector: 'lucide-icon',
  template: '',
  styles: [`:host { background: currentColor; mask-position: center; mask-repeat: no-repeat; mask-size: contain; }`],
  host: {
    'aria-hidden': 'true',
    '[style.width.px]': 'size()',
    '[style.height.px]': 'size()',
    '[style.mask-image]': 'image()'
  }
})
export class RadarIcon {
  readonly name = input.required<string>();
  readonly size = input(24);
  protected readonly image = computed(() =>
    icons.has(this.name()) ? `url("/media/icons/${this.name()}.svg")` : 'none'
  );
}
