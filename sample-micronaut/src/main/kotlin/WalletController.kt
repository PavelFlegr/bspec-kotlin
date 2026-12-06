package com.example.wallet

import io.bspec.annotations.BspecDsl.queryList
import io.bspec.annotations.BspecSubsystem
import io.bspec.annotations.Policy
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.Index
import io.micronaut.data.annotation.Indexes
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Post
import io.micronaut.http.client.annotation.Client
import io.micronaut.retry.annotation.Retryable
import io.micronaut.security.annotation.Secured
import jakarta.transaction.Transactional
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.PositiveOrZero
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

@BspecSubsystem("Wallet", layer = "base")
@Policy(
    resource = "Wallet",
    rules = [
        "mutate balance if actor in AccountHolder",
        "mutate state if actor in RiskOfficer",
    ],
)
@Policy(
    resource = "Transfer",
    rules = [
        "mutate state if actor in RiskOfficer",
    ],
)
object WalletDomain

enum class WalletState { Open, Locked }
enum class TransferState { Completed, Reversed }

@MappedEntity
@Indexes(Index(columns = ["ownerEmail"], unique = true))
class Wallet(
    @Id val id: Long = 0L,
    var ownerEmail: String,
    @PositiveOrZero var balance: Int,
    var state: WalletState = WalletState.Open,
)

@MappedEntity
@Index(columns = ["wallet"])
class Transfer(
    @Id val id: Long = 0L,
    var wallet: Wallet,
    @Positive var amount: Int,
    var state: TransferState = TransferState.Completed,
)

@Client("/fraud")
interface FraudClient {
    @Post("/check")
    @Retryable(attempts = "3")
    suspend fun checkFraud(wallet: Wallet, amount: Int)
}

@Controller("/wallets")
class WalletController(
    private val fraudClient: FraudClient,
) {
    @Post("/{wallet}/withdraw")
    @Secured("AccountHolder")
    @Transactional
    suspend fun withdraw(wallet: Wallet, amount: Int): Transfer = coroutineScope {
        fraudClient.checkFraud(wallet, amount)
        require(wallet.state == WalletState.Open)
        require(amount > 0)
        require(wallet.balance >= amount)
        wallet.balance = wallet.balance - amount
        val transfer = Transfer(
            id = 0L,
            wallet = wallet,
            amount = amount,
            state = TransferState.Completed,
        )
        transfer
    }

    @Post("/{wallet}/lock")
    @Secured("RiskOfficer")
    @Transactional
    suspend fun lockWallet(wallet: Wallet) = withContext(Dispatchers.IO) {
        require(wallet.state == WalletState.Open)
        wallet.state = WalletState.Locked
    }

    @Get("/{wallet}/transfers")
    @Secured("AccountHolder", "RiskOfficer")
    suspend fun listTransfers(wallet: Wallet): List<Transfer> {
        return queryList<Transfer>("wallet" to wallet)
    }
}
