package com.example.billing

import io.bspec.annotations.BspecSubsystem
import io.bspec.annotations.Policy
import io.bspec.annotations.BspecDsl.queryList
import jakarta.annotation.security.RolesAllowed
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import jakarta.transaction.Transactional
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.PositiveOrZero
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam

@BspecSubsystem("Billing", layer = "base")
@Policy(
    resource = "Account",
    rules = [
        "mutate balance if actor in Customer",
        "mutate state if actor in Admin",
    ],
)
@Policy(
    resource = "Order",
    rules = [
        "mutate state if actor in Admin",
    ],
)
object BillingDomain

enum class AccountStatus { Active, Frozen }
enum class OrderStatus { Pending, Paid, Cancelled }

@Entity
class Account(
    @Id val id: Long = 0L,
    @Column(unique = true) var email: String,
    @PositiveOrZero var balance: Int,
    var state: AccountStatus = AccountStatus.Active,
)

@Entity
@Table(indexes = [Index(columnList = "account")])
class Order(
    @Id val id: Long = 0L,
    @ManyToOne var account: Account,
    @Positive var amount: Int,
    var state: OrderStatus = OrderStatus.Pending,
)

@Path("/accounts")
class BillingResource {

    @POST
    @Path("/{account}/orders")
    @RolesAllowed("Customer")
    @Transactional
    fun createOrder(@PathParam("account") account: Account, amount: Int): Order {
        require(account.state == AccountStatus.Active)
        require(amount > 0)
        require(account.balance >= amount)
        account.balance = account.balance - amount
        val order = Order(
            id = 0L,
            account = account,
            amount = amount,
            state = OrderStatus.Pending,
        )
        return order
    }

    @POST
    @Path("/{account}/freeze")
    @RolesAllowed("Admin")
    @Transactional
    fun freezeAccount(@PathParam("account") account: Account) {
        require(account.state == AccountStatus.Active)
        account.state = AccountStatus.Frozen
    }

    @GET
    @Path("/{account}/orders")
    @RolesAllowed("Customer", "Admin")
    fun listOrders(@PathParam("account") account: Account): List<Order> {
        return queryList<Order>("account" to account)
    }
}
