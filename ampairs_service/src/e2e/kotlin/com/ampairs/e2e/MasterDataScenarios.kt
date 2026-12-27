package com.ampairs.e2e

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Customers and products edited on several devices. */
class MasterDataScenarios : RealApplication() {

    @Test
    fun `renaming a customer does not touch what they owe`() {
        val shop = Shop(baseUrl)
        shop.phoneDevice.push("/payment/v1/ledger-entries", shop.ledgerEntryFor(shop.invoice(1)))

        shop.phoneDevice.push(CUSTOMERS, mapOf("uid" to shop.customer, "name" to "Ravi & Sons", "phone" to "9876543210", "country_code" to 91))

        val customer = shop.secondDevice().pull(CUSTOMERS).single()
        assertEquals("Ravi & Sons", customer["name"].asString())
        assertAmount(1050.0, customer["outstanding_amount"])
        assertEquals("India", customer["country"].asString(), "the app leaves the usual country out of its request")
    }

    @Test
    fun `customer groups and types made on a device keep their id, also when their code changes`() {
        val shop = Shop(baseUrl)
        for ((resource, code) in mapOf("/customer/v1/groups" to "group_code", "/customer/v1/types" to "type_code")) {
            val row = mapOf("uid" to uid("CG"), "name" to "Gold", code to "GOLD", "display_order" to 1)
            shop.phoneDevice.push(resource, row)
            shop.phoneDevice.push(resource, row + mapOf("name" to "Gold plus", code to "GOLD_PLUS"))

            val seen = shop.secondDevice().pull(resource).filter { it["name"].asString().startsWith("Gold") }.map { it["uid"].asString() to it[code].asString() }
            assertEquals(listOf(row["uid"] to "GOLD_PLUS"), seen, resource)
        }
    }

    @Test
    fun `a box of twelve pieces reaches the other device, also when only its size changed`() {
        val shop = Shop(baseUrl)
        val (box, piece) = uid("UNT") to uid("UNT")
        shop.phoneDevice.push("/unit/v1/units", mapOf("uid" to box, "name" to "Box", "short_name" to "BOX"), mapOf("uid" to piece, "name" to "Piece", "short_name" to "PCS"))
        val conversion = mapOf("uid" to uid("UCN"), "entity_id" to shop.product, "base_unit_id" to box, "derived_unit_id" to piece, "multiplier" to 10.0)
        val product = mapOf("id" to shop.product, "name" to "Rice 5kg", "code" to "R5", "mrp" to 500.0, "tax_code" to "1006")
        shop.phoneDevice.push(PRODUCTS, product + ("unit_conversions" to listOf(conversion)))
        val tablet = shop.secondDevice()
        val lastPull = tablet.pull(PRODUCTS).single()["updated_at"].asString()

        shop.phoneDevice.push(PRODUCTS, product + ("unit_conversions" to listOf(conversion + ("multiplier" to 12.0))))

        val changed = tablet.pull(PRODUCTS, since = java.time.Instant.parse(lastPull).plusNanos(1000).toString()).single()
        val seen = changed["unit_conversions"].single()
        assertEquals(listOf(conversion["uid"], box, piece), listOf("uid", "base_unit_id", "derived_unit_id").map { seen[it].asString() })
        assertAmount(12.0, seen["multiplier"])
    }

    private companion object {
        const val CUSTOMERS = "/customer/v1/customers"
        const val PRODUCTS = "/product/v1/products"
    }
}
