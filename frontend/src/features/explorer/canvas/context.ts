import { createContext } from 'react'

/** Canvas actions reachable from node and edge components without prop drilling. */
export const CanvasActions = createContext<{
  toggle: (id: number) => void
  selectEdge: (source: number, target: number) => void
}>({ toggle: () => {}, selectEdge: () => {} })
