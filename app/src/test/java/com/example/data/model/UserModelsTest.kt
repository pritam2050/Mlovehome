package com.example.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserModelsTest {

    @Test
    fun `PhoneNumberUtils normalizes local 10-digit numbers with default country code`() {
        assertEquals("+919876543210", PhoneNumberUtils.normalize("9876543210"))
        assertEquals("+919876543210", PhoneNumberUtils.normalize("98765 43210"))
        assertEquals("+919876543210", PhoneNumberUtils.normalize("09876543210"))
        assertEquals("+14155551234", PhoneNumberUtils.normalize("415-555-1234", "+1"))
    }

    @Test
    fun `PhoneNumberUtils preserves explicit E164 and 00 prefixes`() {
        assertEquals("+919876543210", PhoneNumberUtils.normalize("+91 98765-43210"))
        assertEquals("+447700900123", PhoneNumberUtils.normalize("0044 7700 900123"))
        assertEquals("+14155550199", PhoneNumberUtils.normalize("+1 (415) 555-0199"))
    }

    @Test
    fun `PhoneNumberUtils rejects invalid short or non-phone strings`() {
        assertNull(PhoneNumberUtils.normalize(""))
        assertNull(PhoneNumberUtils.normalize("12345"))
        assertNull(PhoneNumberUtils.normalize("alice@example.com"))
    }

    @Test
    fun `PhoneNumberUtils distinguishes email and validates passwords`() {
        assertTrue(PhoneNumberUtils.isEmailInput("alice@example.com"))
        assertFalse(PhoneNumberUtils.isEmailInput("+919876543210"))
        assertTrue(PhoneNumberUtils.isValidEmail("Alice.Home@Example.com"))
        assertFalse(PhoneNumberUtils.isValidEmail("not-an-email"))

        assertNotNull(PhoneNumberUtils.validatePassword("short"))
        assertNotNull(PhoneNumberUtils.validatePassword("12345678"))
        assertNotNull(PhoneNumberUtils.validatePassword("abcdefgh"))
        assertNull(PhoneNumberUtils.validatePassword("SmartHome1"))
    }

    @Test
    fun `UserRole and UserProfile resolve shared homeId and legacy owner compatibility`() {
        assertEquals(UserRole.OWNER, UserRole.fromString("user"))
        assertEquals(UserRole.OWNER, UserRole.fromString("OWNER"))
        assertEquals(UserRole.FAMILY_MEMBER, UserRole.fromString("FAMILY_MEMBER"))
        assertEquals(UserRole.ADMIN, UserRole.fromString("admin"))

        val legacyOwner = UserProfile(uid = "owner_1", email = "o@home.io", role = "user", homeId = "")
        assertEquals("owner_1", legacyOwner.effectiveHomeId())
        assertTrue(legacyOwner.canManageFamily)
        assertFalse(legacyOwner.isFamilyMember)

        val familyMember = UserProfile(
            uid = "fam_1",
            firstName = "Sam",
            lastName = "Home",
            email = "sam@home.io",
            role = UserProfile.ROLE_FAMILY_MEMBER,
            homeId = "owner_1",
            isActive = true,
            addedBy = "owner_1",
        )
        assertEquals("owner_1", familyMember.effectiveHomeId())
        assertEquals("Sam Home", familyMember.fullName)
        assertTrue(familyMember.isFamilyMember)
        assertFalse(familyMember.canManageFamily)
    }
}
