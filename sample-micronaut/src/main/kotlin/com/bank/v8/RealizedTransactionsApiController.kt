package com.bank.v8

import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.security.annotation.Secured

data class TransactionV8Dto(val id: String)

@Controller("/v8/transactions")
class RealizedTransactionsApiController {
    @Get("/{accountId}")
    @Secured("AccountHolder")
    fun getTransactions(accountId: String): TransactionV8Dto {
        return TransactionV8Dto(accountId)
    }
}
