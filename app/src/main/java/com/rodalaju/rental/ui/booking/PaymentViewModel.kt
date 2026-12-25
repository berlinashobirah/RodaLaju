package com.rodalaju.rental.ui.booking

import androidx.lifecycle.ViewModel
import com.rodalaju.rental.data.Bank
import com.rodalaju.rental.data.PayGroup

/** Menyimpan pilihan di layar Pembayaran agar tidak hilang saat layar diputar. */
class PaymentViewModel : ViewModel() {
    var group: PayGroup = PayGroup.VA
    var expanded: PayGroup? = PayGroup.VA
    var bank: Bank = Bank.BCA

    var proofBytes: ByteArray? = null
    var proofName: String = ""
    var proofSizeLabel: String = ""

    fun clearProof() {
        proofBytes = null
        proofName = ""
        proofSizeLabel = ""
    }
}
