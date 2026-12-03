package com.mekha.ffi

import kotlin.test.Test
import kotlin.test.assertEquals

class PricingTest {
    private val t07Lines = listOf(
        CartLine(8500, 2u, emptyList()),
        CartLine(7500, 1u, emptyList()),
        CartLine(9000, 1u, emptyList()),
        CartLine(5500, 1u, emptyList()),
    )

    @Test
    fun designT07BillCrossesFfi() {
        val q = quote(t07Lines, Discount.FixedSatang(2000), PricingSettings(500u, 700u, true))
        assertEquals(Quote(39000, 2000, 1850, 2542, 38850), q)
    }

    @Test
    fun designT08EqualSplit() = assertEquals(listOf(9713L, 9713L, 9712L, 9712L), splitEqual(38850, 4u))

    @Test
    fun zeroPeopleIsEmpty() = assertEquals(emptyList(), splitEqual(38850, 0u))

    @Test
    fun unitsSumToTotal() = assertEquals(38850L, splitByUnits(38850, t07Lines).sum())
}
