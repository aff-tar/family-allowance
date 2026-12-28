package com.familyallowance.app

import android.graphics.Bitmap
import android.graphics.Color
import com.familyallowance.app.domain.model.ChildMember
import com.familyallowance.app.domain.model.ChildStatus
import com.familyallowance.app.domain.model.MemberStatus
import com.familyallowance.app.domain.model.ParentMember
import com.familyallowance.app.domain.usecase.AvatarCompressor
import com.familyallowance.app.domain.usecase.FormValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.math.BigDecimal
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class FormValidatorAndAvatarTest {

    @Test
    fun validatesAmountsEmailsSpreadsheetIdsAndLastParentGuard() {
        assertEquals(BigDecimal("12.50"), FormValidator.parsePositiveAmount("12.50"))
        assertEquals(BigDecimal("1000"), FormValidator.parsePositiveAmount("1,000"))
        assertEquals(BigDecimal("1250.50"), FormValidator.parsePositiveAmount("1,250.50"))
        assertEquals(BigDecimal("1250.50"), FormValidator.parsePositiveAmount("1.250,50"))
        assertEquals(BigDecimal("12.50"), FormValidator.parsePositiveAmount("12,50"))
        assertNull(FormValidator.parsePositiveAmount("0"))
        assertNull(FormValidator.parsePositiveAmount("-5"))
        assertNull(FormValidator.parsePositiveAmount("abc"))

        assertTrue(FormValidator.isValidEmail("user@example.com"))
        assertFalse(FormValidator.isValidEmail("not-an-email"))

        val url = "https://docs.google.com/spreadsheets/d/1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms/edit#gid=0"
        assertEquals("1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms", FormValidator.extractSpreadsheetId(url))
        assertEquals(
            "1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms",
            FormValidator.extractSpreadsheetId("familyallowance://link?sheetId=1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms")
        )
        assertNull(FormValidator.extractSpreadsheetId("short"))

        val parents = listOf(
            ParentMember("p1", "P1", "p1@example.com", true, MemberStatus.ACTIVE, "", ""),
        )
        assertFalse(FormValidator.canDeactivateParent("p1", parents))

        val children = listOf(
            ChildMember("c1", "C1", "c1@example.com", BigDecimal.TEN, 7, true, false, ChildStatus.ACTIVE, "", ""),
        )
        assertTrue(FormValidator.hasDuplicateActiveChildEmail("C1@example.com", children))
        assertFalse(FormValidator.hasDuplicateActiveChildEmail("C1@example.com", children, excludeChildId = "c1"))
    }

    @Test
    fun avatarCompressorEnforcesDimensionsAndBase64SizeUnder45000Chars() {
        val noisy = Bitmap.createBitmap(512, 384, Bitmap.Config.ARGB_8888)
        val rng = Random(42)
        for (x in 0 until 512) {
            for (y in 0 until 384) {
                noisy.setPixel(x, y, Color.rgb(rng.nextInt(256), rng.nextInt(256), rng.nextInt(256)))
            }
        }
        val compressed = AvatarCompressor.compress(noisy)
        assertEquals(AvatarCompressor.MIME_WEBP, compressed.mimeType)
        assertTrue(compressed.width <= 128)
        assertTrue(compressed.height <= 128)
        assertTrue(
            "Base64 length ${compressed.base64.length} must be < ${AvatarCompressor.MAX_BASE64_CHARS}",
            compressed.base64.length < AvatarCompressor.MAX_BASE64_CHARS
        )
        assertNotNull(compressed.base64)
    }
}
