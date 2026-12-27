package com.ampairs.payment.service

import com.ampairs.customer.domain.service.CustomerService
import com.ampairs.invoice.domain.model.Invoice
import com.ampairs.invoice.service.InvoiceService
import com.ampairs.payment.domain.enums.AllocationTarget
import com.ampairs.payment.repository.PaymentAllocationRepository
import com.ampairs.setting.service.SettingService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.math.BigDecimal
import java.time.Instant

class OutstandingServiceTest {
    private val allocations = mock<PaymentAllocationRepository>()
    private val invoices = mock<InvoiceService>()
    private val service = OutstandingService(allocations, invoices, mock<CustomerService>(), mock<SettingService>())

    private fun invoice(id: String, date: String) = Invoice().apply {
        uid = id; invoiceNumber = "NO-$id"; totalCost = 100.0; invoiceDate = Instant.parse(date)
    }

    @Test
    fun `open bills are the billed invoices with something left to pay`() {
        doReturn(listOf(invoice("part", "2026-01-01T00:00:00Z"), invoice("paid", "2026-01-02T00:00:00Z"), invoice("open", "2026-01-03T00:00:00Z")))
            .whenever(invoices).getBilledInvoices("CUS-1")
        whenever(allocations.allocatedTotalForTarget(any(), any())).thenReturn(BigDecimal.ZERO)
        whenever(allocations.allocatedTotalForTarget(AllocationTarget.INVOICE, "part")).thenReturn(BigDecimal("40"))
        whenever(allocations.allocatedTotalForTarget(AllocationTarget.INVOICE, "paid")).thenReturn(BigDecimal("100"))

        val bills = service.openBills("CUS-1", asOf = Instant.parse("2026-02-10T00:00:00Z"))

        assertEquals(listOf("part" to 60.0, "open" to 100.0), bills.map { it.billUid to it.outstanding.toDouble() })
        assertEquals(listOf(40L, 38L), bills.map { it.daysOverdue })
        assertEquals("NO-part", bills.first().billNo)
    }
}
