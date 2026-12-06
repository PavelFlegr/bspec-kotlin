@file:Suppress("DEPRECATION")

package io.bspec.compiler

import org.jetbrains.kotlin.ir.IrElement
import org.jetbrains.kotlin.ir.declarations.IrFunction
import org.jetbrains.kotlin.ir.declarations.IrValueParameter
import org.jetbrains.kotlin.ir.expressions.IrBody
import org.jetbrains.kotlin.ir.expressions.IrCall
import org.jetbrains.kotlin.ir.expressions.IrConst
import org.jetbrains.kotlin.ir.expressions.IrConstructorCall
import org.jetbrains.kotlin.ir.expressions.IrExpression
import org.jetbrains.kotlin.ir.types.IrType
import org.jetbrains.kotlin.ir.visitors.IrElementVisitorVoid
import org.jetbrains.kotlin.ir.visitors.acceptChildrenVoid

internal fun IrExpression.constValue(): Any? = (this as? IrConst<*>)?.value

internal fun IrExpression.constString(): String? = constValue() as? String

internal fun IrExpression.constBool(): Boolean? = constValue() as? Boolean

internal fun IrExpression.constInt(): Int? = constValue() as? Int

internal fun IrFunction.compatRegularParams(): List<IrValueParameter> =
    valueParameters

internal fun IrCall.compatRegArgs(): List<IrExpression?> =
    (0 until valueArgumentsCount).map { getValueArgument(it) }

internal fun IrCall.compatRegArg(index: Int): IrExpression? =
    if (index in 0 until valueArgumentsCount) getValueArgument(index) else null

internal fun IrCall.compatExtRecv(): IrExpression? =
    extensionReceiver

internal fun IrCall.compatTypeArg(index: Int): IrType? =
    if (index in 0 until typeArgumentsCount) getTypeArgument(index) else null

internal fun IrConstructorCall.compatArg(index: Int): IrExpression? =
    if (index in 0 until valueArgumentsCount) getValueArgument(index) else null

internal fun IrConstructorCall.compatArgByName(name: String): IrExpression? {
    val idx = symbol.owner.valueParameters.indexOfFirst { it.name.asString() == name }
    return if (idx in 0 until valueArgumentsCount) getValueArgument(idx) else null
}

internal fun IrConstructorCall.compatParamArgs(): List<Pair<IrValueParameter, IrExpression?>> =
    symbol.owner.valueParameters.mapIndexed { idx, param ->
        param to (if (idx < valueArgumentsCount) getValueArgument(idx) else null)
    }

internal fun IrBody.containsCallNamed(name: String): Boolean {
    var found = false
    acceptChildrenVoid(object : IrElementVisitorVoid {
        override fun visitElement(element: IrElement) {
            if (!found) element.acceptChildrenVoid(this)
        }
        override fun visitCall(expression: IrCall) {
            if (expression.symbol.owner.name.asString() == name) found = true
            super.visitCall(expression)
        }
    })
    return found
}
