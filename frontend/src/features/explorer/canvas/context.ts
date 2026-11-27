import { createContext } from 'react'

/** Stable callbacks for node chrome, provided once instead of being copied into every node's data. */
export const CanvasActions = createContext<{ toggle: (id: number) => void }>({ toggle: () => {} })
