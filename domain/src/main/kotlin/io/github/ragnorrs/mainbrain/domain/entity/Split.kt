package io.github.ragnorrs.mainbrain.domain.entity

data class Split(val cut: MergeLink, val below: Set<EntityId>) {

    companion object {

        fun between(links: List<MergeLink>, one: EntityId, other: EntityId): Split? {
            val above = links.associateBy { it.merged }
            val fromOne = upwardFrom(one, above)
            val fromOther = upwardFrom(other, above)
            val joined = headOf(one, fromOne) == headOf(other, fromOther)
            val cut = ((fromOne - fromOther.toSet()) + (fromOther - fromOne.toSet()))
                .takeIf { joined }
                ?.minWithOrNull(compareBy<MergeLink> { it.score }.thenBy { it.merged })
            return cut?.let { Split(it, membersBelow(it.merged, links)) }
        }

        private fun upwardFrom(contact: EntityId, above: Map<EntityId, MergeLink>): List<MergeLink> {
            val met = mutableSetOf(contact)
            return generateSequence(above[contact]) { above[it.canonical] }
                .takeWhile { met.add(it.canonical) }
                .toList()
        }

        private fun headOf(contact: EntityId, chain: List<MergeLink>): EntityId =
            chain.lastOrNull()?.canonical ?: contact

        private fun membersBelow(top: EntityId, links: List<MergeLink>): Set<EntityId> {
            val merged = links.groupBy({ it.canonical }, { it.merged })
            val members = mutableSetOf(top)
            val waiting = ArrayDeque(members)
            while (waiting.isNotEmpty()) {
                waiting += merged[waiting.removeFirst()].orEmpty().filter { members.add(it) }
            }
            return members
        }
    }
}
