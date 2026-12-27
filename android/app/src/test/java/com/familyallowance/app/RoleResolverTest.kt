package com.familyallowance.app

import com.familyallowance.app.domain.model.AvatarRecord
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.FamilySettings
import com.familyallowance.app.domain.model.FamilySnapshot
import com.familyallowance.app.domain.model.MemberStatus
import com.familyallowance.app.domain.model.ParentMember
import com.familyallowance.app.domain.model.AllowanceTransaction
import com.familyallowance.app.domain.model.TransactionType
import com.familyallowance.app.domain.model.UserRole
import com.familyallowance.app.domain.usecase.RoleResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class RoleResolverTest {

    private val parents = listOf(
        ParentMember("p1", "Parent 1", "parent1@example.com", true, MemberStatus.ACTIVE, "", ""),
        ParentMember("p2", "Inactive", "inactive@example.com", false, MemberStatus.INACTIVE, "", ""),
    )

    private val children = listOf(
        ChildMember("c1", "Child 1", "child1@example.com", BigDecimal("50"), 7, true, false, ChildStatus.ACTIVE, "", ""),
        ChildMember("c2", "Child 2", "child2@example.com", BigDecimal("30"), 7, true, false, ChildStatus.ACTIVE, "", ""),
        ChildMember("c3", "Archived", "archived@example.com", BigDecimal("30"), 7, true, false, ChildStatus.ARCHIVED, "", ""),
    )

    @Test
    fun resolvesParentChildAndUnauthorizedCaseInsensitively() {
        assertEquals(UserRole.Parent, RoleResolver.resolve("PARENT1@EXAMPLE.COM", parents, children))
        assertEquals(UserRole.Child("c1"), RoleResolver.resolve(" Child1@example.com ", parents, children))
        assertEquals(UserRole.Unauthorized, RoleResolver.resolve("inactive@example.com", parents, children))
        assertEquals(UserRole.Unauthorized, RoleResolver.resolve("archived@example.com", parents, children))
        assertEquals(UserRole.Unauthorized, RoleResolver.resolve("stranger@example.com", parents, children))
    }

    @Test
    fun scopeSnapshotForRoleStripsSiblingsAndParentsForChild() {
        val full = FamilySnapshot(
            spreadsheetId = "sheet123",
            settings = FamilySettings(),
            parents = parents,
            children = children,
            avatarsByChildId = mapOf(
                "c1" to AvatarRecord("c1", "image/webp", "abc", "", ""),
                "c2" to AvatarRecord("c2", "image/webp", "def", "", ""),
            ),
            categories = emptyList(),
            transactions = listOf(
                AllowanceTransaction("t1", "2026-12-01T00:00:00Z", "2026-12", "c1", TransactionType.DEPOSIT, BigDecimal("50"), BigDecimal("50"), "", "", "", "", false, "", ""),
                AllowanceTransaction("t2", "2026-12-01T00:00:00Z", "2026-12", "c2", TransactionType.DEPOSIT, BigDecimal("30"), BigDecimal("30"), "", "", "", "", false, "", ""),
            ),
            balancesByChildId = mapOf("c1" to BigDecimal("50.00"), "c2" to BigDecimal("30.00")),
            role = UserRole.Parent,
        )

        val scoped = RoleResolver.scopeSnapshotForRole(full, UserRole.Child("c1"))
        assertTrue(scoped.parents.isEmpty())
        assertEquals(listOf("c1"), scoped.children.map { it.childId })
        assertEquals(setOf("c1"), scoped.avatarsByChildId.keys)
        assertEquals(listOf("t1"), scoped.transactions.map { it.txId })
        assertEquals(setOf("c1"), scoped.balancesByChildId.keys)
    }
}
