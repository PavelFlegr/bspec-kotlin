package com.bank.v7

import io.micronaut.http.HttpResponse
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.Get
import io.micronaut.http.annotation.Post
import io.micronaut.security.annotation.Secured

data class TransactionDto(val id: String)

class GeneratedApiClientImpl {
    fun fetchExternal(accountId: String): TransactionDto = TransactionDto(accountId)
}

@Controller("/v7/transactions")
class RealizedTransactionsApiController(
    private val apiClient: GeneratedApiClientImpl,
) {
    @Get("/{accountId}")
    @Secured("AccountHolder")
    fun getTransactions(accountId: String): TransactionDto {
        val dto = apiClient.fetchExternal(accountId)
        return dto
    }

    @Get("/{accountId}/paged")
    @Secured("AccountHolder")
    fun getTransactions(accountId: String, page: Int): HttpResponse<Unit> {
        return HttpResponse.ok()
    }

    @Post("/stub")
    fun generatedStub(): TransactionDto = TODO("generated stub")
}
