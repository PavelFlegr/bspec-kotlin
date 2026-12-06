@file:OptIn(org.jetbrains.kotlin.ir.symbols.UnsafeDuringIrConstructionAPI::class)

package io.bspec.compiler

import org.jetbrains.kotlin.ir.IrElement
import org.jetbrains.kotlin.ir.declarations.IrFunction
import org.jetbrains.kotlin.ir.declarations.IrParameterKind
import org.jetbrains.kotlin.ir.declarations.IrValueParameter
import org.jetbrains.kotlin.ir.expressions.IrBody
import org.jetbrains.kotlin.ir.expressions.IrCall
import org.jetbrains.kotlin.ir.expressions.IrConst
import org.jetbrains.kotlin.ir.expressions.IrConstructorCall
import org.jetbrains.kotlin.ir.expressions.IrExpression
import org.jetbrains.kotlin.ir.types.IrType
import org.jetbrains.kotlin.ir.visitors.IrVisitorVoid
import org.jetbrains.kotlin.ir.visitors.acceptChildrenVoid

internal fun IrExpression.constValue(): Any? = (this as? IrConst)?.value

internal fun IrExpression.constString(): String? = constValue() as? String

internal fun IrExpression.constBool(): Boolean? = constValue() as? Boolean

internal fun IrExpression.constInt(): Int? = constValue() as? Int

internal fun IrFunction.compatRegularParams(): List<IrValueParameter> =
    parameters.filter { it.kind == IrParameterKind.Regular }

internal fun IrCall.compatRegArgs(): List<IrExpression?> =
    symbol.owner.parameters.withIndex()
        .filter { it.value.kind == IrParameterKind.Regular }
        .map { arguments.getOrNull(it.index) }

internal fun IrCall.compatRegArg(index: Int): IrExpression? =
    compatRegArgs().getOrNull(index)

internal fun IrCall.compatExtRecv(): IrExpression? {
    val idx = symbol.owner.parameters.indexOfFirst { it.kind == IrParameterKind.ExtensionReceiver }
    return if (idx >= 0) arguments.getOrNull(idx) else null
}

internal fun IrCall.compatTypeArg(index: Int): IrType? =
    typeArguments.getOrNull(index)

internal fun IrConstructorCall.compatArg(index: Int): IrExpression? =
    arguments.getOrNull(index)

internal fun IrConstructorCall.compatArgByName(name: String): IrExpression? {
    val idx = symbol.owner.parameters.indexOfFirst { it.name.asString() == name }
    return if (idx >= 0) arguments.getOrNull(idx) else null
}

internal fun IrConstructorCall.compatParamArgs(): List<Pair<IrValueParameter, IrExpression?>> =
    symbol.owner.parameters.withIndex()
        .filter { it.value.kind == IrParameterKind.Regular }
        .map { it.value to arguments.getOrNull(it.index) }

internal fun IrBody.containsCallNamed(name: String): Boolean {
    var found = false
    acceptChildrenVoid(object : IrVisitorVoid() {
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
