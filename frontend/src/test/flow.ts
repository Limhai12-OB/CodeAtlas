/**
 * jsdom has no layout engine. XYFlow needs element sizes, ResizeObserver and DOMMatrixReadOnly to decide
 * what is visible; these shims give it a fixed 1200×800 viewport so the canvas renders in tests.
 */
export function installFlowShims() {
  class ResizeObserverShim {
    private readonly callback: ResizeObserverCallback
    constructor(callback: ResizeObserverCallback) {
      this.callback = callback
    }
    observe(target: Element) {
      this.callback([{ target, contentRect: { width: 1200, height: 800 } } as unknown as ResizeObserverEntry], this as never)
    }
    unobserve() {}
    disconnect() {}
  }
  globalThis.ResizeObserver = ResizeObserverShim as unknown as typeof ResizeObserver

  class DOMMatrixReadOnlyShim {
    m22: number
    constructor(transform?: string) {
      const scale = transform?.match(/scale\(([0-9.]+)\)/)?.[1]
      this.m22 = scale ? Number(scale) : 1
    }
  }
  globalThis.DOMMatrixReadOnly = DOMMatrixReadOnlyShim as unknown as typeof DOMMatrixReadOnly

  for (const [prop, value] of [
    ['offsetWidth', 1200],
    ['offsetHeight', 800],
    ['clientWidth', 1200],
    ['clientHeight', 800],
  ] as const) {
    Object.defineProperty(HTMLElement.prototype, prop, { configurable: true, get: () => value })
  }
  // SVG path measurements used by edge labels.
  Object.defineProperty(SVGElement.prototype, 'getBBox', {
    configurable: true,
    value: () => ({ x: 0, y: 0, width: 40, height: 14 }),
  })
}
