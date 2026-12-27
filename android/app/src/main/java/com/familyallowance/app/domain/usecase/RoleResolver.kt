package com.familyallowance.app.domain.usecase

import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.FamilySnapshot
import com.familyallowance.app.domain.model.MemberStatus
import com.familyallowance.app.domain.model.ParentMember
import com.familyallowance.app.domain.model.UserRole

object RoleResolver {

    fun resolve(
        signedInEmail: String,
        parents: List<ParentMember>,
        children: List<ChildMember>,
    ): UserRole {
        val normalized = signedInEmail.trim().lowercase()
        if (normalized.isEmpty()) return UserRole.Unauthorized

        val isParent = parents.any {
            it.status == MemberStatus.ACTIVE && it.email.trim().lowercase() == normalized
        }
        if (isParent) return UserRole.Parent

        val matchingChild = children.firstOrNull {
            it.status == ChildStatus.ACTIVE && it.email.trim().lowercase() == normalized
        }
        if (matchingChild != null) return UserRole.Child(matchingChild.childId)

        return UserRole.Unauthorized
    }

    /**
     * Enforces UI-level data isolation for Child accounts by stripping sibling data,
     * sibling avatars, sibling transactions, and parent records before reaching any ViewModel.
     */
    fun scopeSnapshotForRole(snapshot: FamilySnapshot, role: UserRole): FamilySnapshot {
        return when (role) {
            is UserRole.Parent -> snapshot.copy(role = role)
            is UserRole.Child -> {
                val ownChild = snapshot.children.filter { it.childId == role.childId }
                val ownAvatar = snapshot.avatarsByChildId[role.childId]?.let { mapOf(role.childId to it) }
                    ?: emptyMap()
                val ownTransactions = snapshot.transactions.filter { it.childId == role.childId }
                val ownBalance = snapshot.balancesByChildId[role.childId]?.let { mapOf(role.childId to it) }
                    ?: emptyMap()
                snapshot.copy(
                    parents = emptyList(),
                    children = ownChild,
                    avatarsByChildId = ownAvatar,
                    transactions = ownTransactions,
                    balancesByChildId = ownBalance,
                    role = role,
                )
            }
            is UserRole.Unauthorized -> snapshot.copy(
                parents = emptyList(),
                children = emptyList(),
                avatarsByChildId = emptyMap(),
                transactions = emptyList(),
                balancesByChildId = emptyMap(),
                role = role,
            )
        }
    }
}
