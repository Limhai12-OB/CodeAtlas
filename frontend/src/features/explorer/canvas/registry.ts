import type { ViewNode } from '@/api/graph'
import { BoxNode, ContainerNode, MemberNode } from './nodes'
import { RelationEdge } from './RelationEdge'

export const nodeTypes = { container: ContainerNode, box: BoxNode, member: MemberNode }

export function nodeTypeFor(node: ViewNode, container: boolean): keyof typeof nodeTypes {
  if (container) return 'container'
  if (node.kind === 'METHOD' || node.kind === 'CONSTRUCTOR' || node.kind === 'FIELD') return 'member'
  return 'box'
}

export const edgeTypes = { relation: RelationEdge }
