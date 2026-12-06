@file:OptIn(org.jetbrains.kotlin.ir.symbols.UnsafeDuringIrConstructionAPI::class)

package io.bspec.compiler

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.ir.IrStatement
import org.jetbrains.kotlin.ir.declarations.*
import org.jetbrains.kotlin.ir.expressions.*
import org.jetbrains.kotlin.ir.types.IrSimpleType
import org.jetbrains.kotlin.ir.types.IrType
import org.jetbrains.kotlin.ir.types.classOrNull
import org.jetbrains.kotlin.ir.types.typeOrNull
import org.jetbrains.kotlin.ir.util.*
import org.jetbrains.kotlin.ir.visitors.IrVisitorVoid
import org.jetbrains.kotlin.ir.visitors.acceptChildrenVoid
import org.jetbrains.kotlin.name.FqName
import java.io.File

class BspecIrGenerationExtension(
    private val outputFile: String,
) : IrGenerationExtension {

    private val pkg = "io.bspec.annotations"
    private val fqSubsystem = FqName("$pkg.BspecSubsystem")
    private val fqGroups = FqName("$pkg.BspecGroups")
    private val fqResource = FqName("$pkg.Resource")
    private val fqPii = FqName("$pkg.Pii")
    private val fqIndex = FqName("$pkg.Index")
    private val fqUnique = FqName("$pkg.Unique")
    private val fqRelation = FqName("$pkg.Relation")
    private val fqInvariant = FqName("$pkg.Invariant")
    private val fqPolicy = FqName("$pkg.Policy")
    private val fqSystem = FqName("$pkg.System")
    private val fqExternalSystem = FqName("$pkg.ExternalSystem")
    private val fqAction = FqName("$pkg.Action")
    private val fqPermission = FqName("$pkg.Permission")
    private val fqHelperFn = FqName("$pkg.HelperFn")
    private val fqEvent = FqName("$pkg.Event")

    // Jakarta EE / Javax EE annotations (matched by FqName — zero runtime dependency on EE jars)
    private fun eeFqs(subPkg: String, name: String): List<FqName> =
        listOf(FqName("jakarta.$subPkg.$name"), FqName("javax.$subPkg.$name"))

    private val fqEntity = eeFqs("persistence", "Entity") + FqName("io.micronaut.data.annotation.MappedEntity")
    private val fqTable = eeFqs("persistence", "Table")
    private val fqColumn = eeFqs("persistence", "Column")
    private val fqId = eeFqs("persistence", "Id") + FqName("io.micronaut.data.annotation.Id")
    private val fqVersion = eeFqs("persistence", "Version") + FqName("io.micronaut.data.annotation.Version")
    private val fqTransient = eeFqs("persistence", "Transient") + FqName("io.micronaut.data.annotation.Transient")

    private val fqTransactional = eeFqs("transaction", "Transactional") + listOf(
        FqName("io.micronaut.transaction.annotation.Transactional"),
        FqName("io.micronaut.transaction.annotation.TransactionalAdvice"),
        FqName("org.springframework.transaction.annotation.Transactional"),
    )
    private val fqRolesAllowed = eeFqs("annotation.security", "RolesAllowed") +
        FqName("io.micronaut.security.annotation.Secured")

    private val fqPath = eeFqs("ws.rs", "Path")
    private val fqGet = eeFqs("ws.rs", "GET")
    private val fqPost = eeFqs("ws.rs", "POST")
    private val fqPut = eeFqs("ws.rs", "PUT")
    private val fqDelete = eeFqs("ws.rs", "DELETE")
    private val fqPatch = eeFqs("ws.rs", "PATCH")
    private val fqJaxRsMethods = fqGet + fqPost + fqPut + fqDelete + fqPatch

    // Micronaut HTTP, Client, Data, Retry annotations
    private val fqMnController = FqName("io.micronaut.http.annotation.Controller")
    private val fqMnClient = FqName("io.micronaut.http.client.annotation.Client")
    private val fqMnGet = FqName("io.micronaut.http.annotation.Get")
    private val fqMnPost = FqName("io.micronaut.http.annotation.Post")
    private val fqMnPut = FqName("io.micronaut.http.annotation.Put")
    private val fqMnDelete = FqName("io.micronaut.http.annotation.Delete")
    private val fqMnPatch = FqName("io.micronaut.http.annotation.Patch")
    private val fqMnMethods = listOf(fqMnGet, fqMnPost, fqMnPut, fqMnDelete, fqMnPatch)
    private val fqMnIndexes = FqName("io.micronaut.data.annotation.Indexes")
    private val fqMnIndex = FqName("io.micronaut.data.annotation.Index")
    private val fqMnRetryable = FqName("io.micronaut.retry.annotation.Retryable")

    private val fqPositiveOrZero = eeFqs("validation.constraints", "PositiveOrZero")
    private val fqPositive = eeFqs("validation.constraints", "Positive")
    private val fqMin = eeFqs("validation.constraints", "Min")
    private val fqMax = eeFqs("validation.constraints", "Max")

    private val coroutineScopeFns = setOf(
        "coroutineScope",
        "supervisorScope",
        "withContext",
        "withTimeout",
        "withTimeoutOrNull",
        "runBlocking",
    )

    private val wrapperReturnTypes = setOf(
        "HttpResponse",
        "MutableHttpResponse",
        "ResponseEntity",
        "Optional",
        "Mono",
        "Single",
        "Maybe",
        "Deferred",
    )

    private val listReturnTypes = setOf(
        "List",
        "MutableList",
        "Set",
        "Collection",
        "Iterable",
        "Flow",
        "Flux",
        "Publisher",
    )

    private val resourceByFq = mutableMapOf<String, String>()
    private val systemByFq = mutableMapOf<String, String>()
    private val externalSystemFqs = mutableSetOf<String>()
    private val helperFns = mutableMapOf<String, Pair<String, Int>>() // kotlin fn name -> (Bspec FnName, paramCount)
    private val actionNameByFn = mutableMapOf<IrSimpleFunction, String>()
    private val seenRoutes = mutableSetOf<String>()
    private val seenPermissions = mutableSetOf<String>()

    private data class EmitContext(
        val scope: MutableSet<String>,
        val expectedReturn: String?,
    )

    override fun generate(moduleFragment: IrModuleFragment, pluginContext: IrPluginContext) {
        val allClasses = moduleFragment.files.flatMap { it.declarations }.filterIsInstance<IrClass>()
        if (allClasses.isEmpty()) return

        resourceByFq.clear()
        systemByFq.clear()
        externalSystemFqs.clear()
        helperFns.clear()
        actionNameByFn.clear()
        seenRoutes.clear()
        seenPermissions.clear()

        var subsystemName = "App"
        var layerName = "base"
        val groups = mutableListOf<String>()
        val resources = mutableListOf<IrClass>()
        val systems = mutableListOf<Pair<IrClass, Boolean>>() // (class, isExternal)
        val relations = mutableListOf<Triple<String, String, String>>()
        val invariants = linkedMapOf<String, String>()
        val policies = linkedMapOf<String, MutableList<String>>()

        // Pass 1: collect top-level domain declarations
        for (cls in allClasses) {
            cls.getAnnotation(fqSubsystem)?.let { ann ->
                subsystemName = ann.strArg(0) ?: subsystemName
                layerName = ann.strArg(1) ?: layerName
            }
            cls.getAnnotation(fqGroups)?.let { ann ->
                groups.addAll(ann.strArrayArg(0))
            }
            if (cls.hasAnnotation(fqResource) || cls.hasAnyAnnotation(fqEntity)) {
                resources.add(cls)
            }
            val sysAnn = cls.getAnnotation(fqSystem)
            val extAnn = cls.getAnnotation(fqExternalSystem)
            if (sysAnn != null) {
                systems.add(cls to false)
            } else if (extAnn != null) {
                externalSystemFqs.add(fqKey(cls))
                systems.add(cls to true)
            } else if (cls.hasAnnotation(fqMnClient)) {
                externalSystemFqs.add(fqKey(cls))
                systems.add(cls to true)
            } else if (!cls.hasAnnotation(fqResource) && !cls.hasAnyAnnotation(fqEntity) && (isJaxRsSystem(cls) || isMicronautSystem(cls))) {
                systems.add(cls to false)
            }
            // Collect @RolesAllowed / @Secured groups from classes and methods so `group <Role>` is emitted
            cls.getAnyAnnotation(fqRolesAllowed)?.let { groups.addAll(extractRoles(it)) }
            for (fn in cls.functions) {
                fn.getAnyAnnotation(fqRolesAllowed)?.let { groups.addAll(extractRoles(it)) }
            }
            for (ann in cls.annotationsNamed(fqRelation)) {
                val n = ann.strArg(0) ?: continue
                val l = ann.strArg(1) ?: continue
                val r = ann.strArg(2) ?: continue
                relations.add(Triple(n, l, r))
            }
            for (ann in cls.annotationsNamed(fqInvariant)) {
                val n = ann.strArg(0) ?: continue
                val e = ann.strArg(1) ?: continue
                invariants.putIfAbsent(n, e)
            }
            for (ann in cls.annotationsNamed(fqPolicy)) {
                val res = ann.strArg(0) ?: continue
                val rules = ann.strArrayArg(1)
                policies.getOrPut(res) { mutableListOf() }.addAll(rules)
            }
        }

        if (resources.isEmpty() && systems.isEmpty()) return

        // Pass 1b: disambiguate resource & system names across packages (prevents duplicate simple-name collisions)
        resourceByFq.putAll(disambiguateClasses(resources) { null })
        systemByFq.putAll(
            disambiguateClasses(systems.map { it.first }) { cls ->
                cls.getAnnotation(fqSystem)?.strArg(0)?.takeIf { it.isNotBlank() }
                    ?: cls.getAnnotation(fqExternalSystem)?.strArg(0)?.takeIf { it.isNotBlank() }
            }
        )

        // Collect Bean Validation invariants now that disambiguated resource names are known
        for (res in resources) {
            collectValidationInvariants(res, resourceByFq[fqKey(res)] ?: res.name.asString(), invariants)
        }

        // Pre-assign unique action names (handling overloaded methods within a system) & register @HelperFn
        for ((sysCls, _) in systems) {
            val usedActions = mutableSetOf<String>()
            for (fn in sysCls.functions) {
                if (fn.hasAnnotation(fqHelperFn)) {
                    helperFns[fn.name.asString()] = toPascal(fn.name.asString()) to fn.regularParams().size
                }
                if (isActionMethod(fn)) {
                    val base = toPascal(fn.name.asString())
                    var candidate = base
                    var suffix = 2
                    while (!usedActions.add(candidate)) {
                        candidate = "${base}${suffix++}"
                    }
                    actionNameByFn[fn] = candidate
                }
            }
        }

        val sb = StringBuilder()
        sb.appendLine("// Generated automatically from Kotlin IR by bspec-kotlin compiler plugin")
        sb.appendLine("subsystem $subsystemName")
        sb.appendLine("layer $layerName")
        sb.appendLine()

        // Groups
        for (g in groups.distinct()) {
            sb.appendLine("group $g")
        }
        if (groups.isNotEmpty()) sb.appendLine()

        // Systems
        for ((sysCls, isExt) in systems) {
            val ann = if (isExt) sysCls.getAnnotation(fqExternalSystem) else sysCls.getAnnotation(fqSystem)
            val sname = systemByFq[fqKey(sysCls)] ?: sysCls.name.asString()
            val sgroups = ann?.strArrayArg(1).orEmpty()
            if (sgroups.isEmpty()) {
                sb.appendLine("system $sname")
            } else {
                sb.appendLine("system $sname in ${sgroups.joinToString(", ")}")
            }
        }
        if (systems.isNotEmpty()) sb.appendLine()

        // Resources
        for (res in resources) {
            emitResource(res, sb)
        }

        // Relations
        for ((n, l, r) in relations.distinct()) {
            sb.appendLine("relation $n($l, $r)")
        }
        if (relations.isNotEmpty()) sb.appendLine()

        // Invariants
        for ((n, expr) in invariants) {
            sb.appendLine("rule $n {")
            sb.appendLine("    $expr")
            sb.appendLine("}")
            sb.appendLine()
        }

        // Policies
        for ((res, rules) in policies) {
            sb.appendLine("policy $res {")
            for (r in rules.distinct()) {
                sb.appendLine("    $r")
            }
            sb.appendLine("}")
            sb.appendLine()
        }

        // External systems first (so callers can reference their actions), then internal systems
        val orderedSystems = systems.sortedBy { if (it.second) 0 else 1 }
        for ((sysCls, isExt) in orderedSystems) {
            val sname = systemByFq[fqKey(sysCls)] ?: sysCls.name.asString()
            sb.appendLine("system $sname")
            sb.appendLine()
            for (fn in sysCls.functions) {
                if (fn.hasAnnotation(fqHelperFn)) {
                    emitHelperFn(fn, sb)
                }
            }
            for (fn in sysCls.functions) {
                if (isActionMethod(fn)) {
                    emitAction(sysCls, sname, fn, isExt, sb)
                }
            }
            for (fn in sysCls.functions) {
                if (fn.hasAnnotation(fqEvent)) {
                    emitEvent(sname, fn, sb)
                }
            }
        }

        val out = File(outputFile)
        out.parentFile?.mkdirs()
        out.writeText(sb.toString())
    }

    private fun fqKey(cls: IrClass): String =
        cls.fqNameWhenAvailable?.asString() ?: cls.name.asString()

    private fun disambiguateClasses(
        classes: List<IrClass>,
        explicitName: (IrClass) -> String?,
    ): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val byBase = classes.groupBy { cls ->
            sanitizeIdent(explicitName(cls) ?: cls.name.asString())
        }
        val globalUsed = mutableSetOf<String>()

        for ((base, group) in byBase) {
            if (group.size == 1) {
                val cls = group[0]
                val name = uniqueName(base, globalUsed)
                result[fqKey(cls)] = name
            } else {
                // Qualify colliding classes with the shortest unique trailing package prefix
                val pkgPartsByCls = group.associateWith { cls ->
                    val fq = fqKey(cls)
                    val parts = fq.split('.').dropLast(1) // drop simple class name
                    parts.filter { it.isNotBlank() }
                }
                var depth = 1
                val maxDepth = pkgPartsByCls.values.maxOfOrNull { it.size } ?: 0
                while (depth <= maxDepth) {
                    val candidates = group.map { cls ->
                        val prefix = pkgPartsByCls[cls].orEmpty().takeLast(depth)
                            .joinToString("") { toPascal(sanitizeIdent(it)) }
                        prefix + base
                    }
                    if (candidates.distinct().size == group.size) break
                    depth++
                }
                for (cls in group) {
                    val prefix = pkgPartsByCls[cls].orEmpty().takeLast(depth.coerceAtMost(maxDepth))
                        .joinToString("") { toPascal(sanitizeIdent(it)) }
                    val candidate = sanitizeIdent(prefix + base)
                    result[fqKey(cls)] = uniqueName(candidate, globalUsed)
                }
            }
        }
        return result
    }

    private fun uniqueName(base: String, used: MutableSet<String>): String {
        if (used.add(base)) return base
        var idx = 2
        while (true) {
            val cand = "${base}_${idx++}"
            if (used.add(cand)) return cand
        }
    }

    private fun sanitizeIdent(raw: String): String {
        val cleaned = raw.replace(Regex("[^A-Za-z0-9_]"), "")
        if (cleaned.isEmpty()) return "Unnamed"
        return if (cleaned[0].isDigit()) "N$cleaned" else cleaned
    }

    private fun isActionMethod(fn: IrSimpleFunction): Boolean =
        fn.hasAnnotation(fqAction) || fn.hasAnyAnnotation(fqJaxRsMethods) || fn.hasAnyAnnotation(fqMnMethods)

    private fun isJaxRsSystem(cls: IrClass): Boolean =
        cls.hasAnyAnnotation(fqPath) || cls.functions.any { it.hasAnyAnnotation(fqJaxRsMethods) }

    private fun isMicronautSystem(cls: IrClass): Boolean =
        cls.hasAnnotation(fqMnController) || cls.functions.any { it.hasAnyAnnotation(fqMnMethods) }

    private fun extractRoles(ann: IrConstructorCall): List<String> =
        ann.strArrayArgByName("value").filter { role ->
            // Filter out Micronaut SecurityRule expressions like "isAuthenticated()", "isAnonymous()"
            role.isNotBlank() && !role.contains("(") && !role.contains(" ")
        }.map { sanitizeIdent(it) }

    private fun collectValidationInvariants(
        cls: IrClass,
        resName: String,
        invariants: MutableMap<String, String>,
    ) {
        val ctorParams = cls.primaryConstructor?.regularParams()?.associateBy { it.name.asString() }.orEmpty()
        for (prop in cls.properties) {
            val rawName = prop.name.asString()
            val ctorParam = ctorParams[rawName]
            val field = toSnake(rawName)
            val targets = listOfNotNull(prop, ctorParam, prop.backingField)
            if (targets.any { it.hasAnyAnnotation(fqPositiveOrZero) }) {
                invariants.putIfAbsent(
                    "R_${resName.uppercase()}_${field.uppercase()}_NON_NEGATIVE",
                    "forall x: $resName => x.$field >= 0",
                )
            }
            if (targets.any { it.hasAnyAnnotation(fqPositive) }) {
                invariants.putIfAbsent(
                    "R_${resName.uppercase()}_${field.uppercase()}_POSITIVE",
                    "forall x: $resName => x.$field > 0",
                )
            }
            targets.firstNotNullOfOrNull { it.getAnyAnnotation(fqMin) }?.let { ann ->
                val v = (ann.argByName("value") as? IrConst)?.value?.toString()
                if (v != null) {
                    invariants.putIfAbsent(
                        "R_${resName.uppercase()}_${field.uppercase()}_MIN",
                        "forall x: $resName => x.$field >= $v",
                    )
                }
            }
            targets.firstNotNullOfOrNull { it.getAnyAnnotation(fqMax) }?.let { ann ->
                val v = (ann.argByName("value") as? IrConst)?.value?.toString()
                if (v != null) {
                    invariants.putIfAbsent(
                        "R_${resName.uppercase()}_${field.uppercase()}_MAX",
                        "forall x: $resName => x.$field <= $v",
                    )
                }
            }
        }
    }

    private fun emitResource(cls: IrClass, sb: StringBuilder) {
        val resName = resourceByFq[fqKey(cls)] ?: cls.name.asString()
        val ann = cls.getAnnotation(fqResource)
        var states = ann?.strArrayArg(0).orEmpty()
        var initial = ann?.strArg(1).orEmpty()
        val compositeUniques = ann?.strArrayArg(2).orEmpty().toMutableList()
        val compositeIndexes = mutableListOf<String>()

        // If no explicit @Resource(states=...), infer states from an enum `state` property (JPA @Entity)
        if (states.isEmpty()) {
            val stateProp = cls.properties.firstOrNull { it.name.asString() == "state" }
            val stateType = stateProp?.getter?.returnType ?: stateProp?.backingField?.type
            val enumCls = stateType?.classOrNull?.owner
            if (enumCls != null && enumCls.kind == ClassKind.ENUM_CLASS) {
                states = enumCls.declarations.filterIsInstance<IrEnumEntry>().map { it.name.asString() }
                val defaultInit = cls.primaryConstructor?.regularParams()
                    ?.firstOrNull { it.name.asString() == "state" }?.defaultValue?.expression
                    ?: stateProp?.backingField?.initializer?.expression
                initial = (defaultInit as? IrGetEnumValue)?.symbol?.owner?.name?.asString()
                    ?: states.firstOrNull().orEmpty()
            }
        }

        // Parse JPA @Table(uniqueConstraints = [...], indexes = [...])
        cls.getAnyAnnotation(fqTable)?.let { tableAnn ->
            val ucs = tableAnn.argByName("uniqueConstraints") as? IrVararg
            for (el in ucs?.elements.orEmpty()) {
                val uc = el as? IrConstructorCall ?: continue
                val cols = uc.strArrayArgByName("columnNames")
                if (cols.isNotEmpty()) compositeUniques.add(cols.joinToString(", "))
            }
            val idxs = tableAnn.argByName("indexes") as? IrVararg
            for (el in idxs?.elements.orEmpty()) {
                val ix = el as? IrConstructorCall ?: continue
                val colList = (ix.argByName("columnList") as? IrConst)?.value as? String ?: continue
                val isU = (ix.argByName("unique") as? IrConst)?.value as? Boolean ?: false
                if (isU) compositeUniques.add(colList) else compositeIndexes.add(colList)
            }
        }

        // Parse Micronaut Data @Indexes / @Index
        cls.getAnnotation(fqMnIndexes)?.let { idxsAnn ->
            val arr = idxsAnn.argByName("value") as? IrVararg
            for (el in arr?.elements.orEmpty()) {
                val ix = el as? IrConstructorCall ?: continue
                val cols = ix.strArrayArgByName("columns")
                if (cols.isEmpty()) continue
                val isU = (ix.argByName("unique") as? IrConst)?.value as? Boolean ?: false
                if (isU) compositeUniques.add(cols.joinToString(", ")) else compositeIndexes.add(cols.joinToString(", "))
            }
        }
        for (ix in cls.annotationsNamed(fqMnIndex)) {
            val cols = ix.strArrayArgByName("columns")
            if (cols.isEmpty()) continue
            val isU = (ix.argByName("unique") as? IrConst)?.value as? Boolean ?: false
            if (isU) compositeUniques.add(cols.joinToString(", ")) else compositeIndexes.add(cols.joinToString(", "))
        }

        sb.appendLine("resource $resName {")
        if (states.isNotEmpty()) {
            sb.appendLine("    states { ${states.joinToString(", ")} }")
            if (initial.isNotEmpty()) {
                sb.appendLine("    initial $initial")
            }
        }
        val emittedFields = mutableSetOf<String>()
        val indexes = mutableListOf<String>()
        val uniques = mutableListOf<String>()
        val ctorParams = cls.primaryConstructor?.regularParams()?.associateBy { it.name.asString() }.orEmpty()

        for (prop in cls.properties) {
            val rawName = prop.name.asString()
            if (rawName == "state") continue
            val ctorParam = ctorParams[rawName]
            val targets = listOfNotNull(prop, ctorParam, prop.backingField)
            // Skip JPA / Micronaut Data persistence metadata fields (@Id, @Version, @Transient)
            if (targets.any { it.hasAnyAnnotation(fqId) || it.hasAnyAnnotation(fqVersion) || it.hasAnyAnnotation(fqTransient) }) {
                continue
            }
            val bname = toSnake(rawName)
            if (!emittedFields.add(bname)) continue
            val isPii = targets.any { it.hasAnnotation(fqPii) }
            val isIdx = targets.any { it.hasAnnotation(fqIndex) }
            val jpaColUnique = targets.firstNotNullOfOrNull { it.getAnyAnnotation(fqColumn) }
                ?.let { (it.argByName("unique") as? IrConst)?.value as? Boolean } == true
            val isUniq = targets.any { it.hasAnnotation(fqUnique) } || jpaColUnique

            val propType = prop.getter?.returnType ?: prop.backingField?.type
            val btype = mapFieldType(propType, isPii)
            sb.appendLine("    $bname : $btype")
            if (isUniq) uniques.add(bname)
            else if (isIdx) indexes.add(bname)
        }
        for (cu in compositeUniques.distinct()) {
            val cols = cu.split(",").map { toSnake(it.trim()) }.filter { it in emittedFields }
            if (cols.isNotEmpty()) sb.appendLine("    unique index (${cols.joinToString(", ")})")
        }
        for (ci in compositeIndexes.distinct()) {
            val cols = ci.split(",").map { toSnake(it.trim()) }.filter { it in emittedFields }
            if (cols.isNotEmpty()) sb.appendLine("    index (${cols.joinToString(", ")})")
        }
        for (u in uniques.distinct()) sb.appendLine("    unique index ($u)")
        for (ix in indexes.distinct()) sb.appendLine("    index ($ix)")
        sb.appendLine("}")
        sb.appendLine()
    }

    private fun emitHelperFn(fn: IrSimpleFunction, sb: StringBuilder) {
        val fname = toPascal(fn.name.asString())
        val regParams = fn.regularParams()
        val params = regParams.joinToString(", ") { p ->
            "${toSnake(p.name.asString())}: ${mapParamType(p.type)}"
        }
        val ctx = EmitContext(
            scope = regParams.map { toSnake(it.name.asString()) }.toMutableSet(),
            expectedReturn = null,
        )
        sb.appendLine("fn $fname($params) {")
        emitBodyStmts(fn.body, "    ", sb, ctx)
        sb.appendLine("}")
        sb.appendLine()
    }

    private fun resolveJaxRsHttp(sysCls: IrClass, fn: IrSimpleFunction): String {
        val method = when {
            fn.hasAnyAnnotation(fqGet) -> "GET"
            fn.hasAnyAnnotation(fqPost) -> "POST"
            fn.hasAnyAnnotation(fqPut) -> "PUT"
            fn.hasAnyAnnotation(fqDelete) -> "DELETE"
            fn.hasAnyAnnotation(fqPatch) -> "PATCH"
            else -> return ""
        }
        val basePath = sysCls.getAnyAnnotation(fqPath)?.strArgByName("value").orEmpty().trim('/')
        val subPath = fn.getAnyAnnotation(fqPath)?.strArgByName("value").orEmpty().trim('/')
        val fullPath = "/" + listOf(basePath, subPath).filter { it.isNotEmpty() }.joinToString("/")
        return "$method $fullPath"
    }

    private fun resolveMicronautHttp(sysCls: IrClass, fn: IrSimpleFunction): String {
        val (method, mAnn) = when {
            fn.hasAnnotation(fqMnGet) -> "GET" to fn.getAnnotation(fqMnGet)
            fn.hasAnnotation(fqMnPost) -> "POST" to fn.getAnnotation(fqMnPost)
            fn.hasAnnotation(fqMnPut) -> "PUT" to fn.getAnnotation(fqMnPut)
            fn.hasAnnotation(fqMnDelete) -> "DELETE" to fn.getAnnotation(fqMnDelete)
            fn.hasAnnotation(fqMnPatch) -> "PATCH" to fn.getAnnotation(fqMnPatch)
            else -> return ""
        }
        val ctrlAnn = sysCls.getAnnotation(fqMnController)
        val basePath = (ctrlAnn?.strArgByName("value")?.takeIf { it.isNotBlank() }
            ?: ctrlAnn?.strArgByName("uri")).orEmpty().trim('/')
        val subPath = (mAnn?.strArgByName("value")?.takeIf { it.isNotBlank() }
            ?: mAnn?.strArgByName("uri")).orEmpty().trim('/')
        val fullPath = "/" + listOf(basePath, subPath).filter { it.isNotEmpty() }.joinToString("/")
        return "$method $fullPath"
    }

    private fun emitAction(sysCls: IrClass, sysName: String, fn: IrSimpleFunction, isExternal: Boolean, sb: StringBuilder) {
        val ann = fn.getAnnotation(fqAction)
        val actMethodName = actionNameByFn[fn] ?: toPascal(fn.name.asString())
        val actName = "$sysName.$actMethodName"
        val http = ann?.strArg(0)?.takeIf { it.isNotBlank() }
            ?: resolveJaxRsHttp(sysCls, fn).takeIf { it.isNotBlank() }
            ?: resolveMicronautHttp(sysCls, fn)
        val idemBy = ann?.strArg(1).orEmpty()
        val timeout = ann?.strArg(2).orEmpty()
        val bestEffort = ann?.boolArg(3) ?: false
        val faults = ann?.strArrayArg(4).orEmpty()

        val regParams = fn.regularParams()
        val params = regParams.joinToString(", ") { p ->
            "${toSnake(p.name.asString())}: ${mapParamType(p.type)}"
        }

        // Permission declaration: @Permission takes precedence, else Jakarta/Javax @RolesAllowed or Micronaut @Secured
        val permAnn = fn.getAnnotation(fqPermission)
        val rolesAnn = fn.getAnyAnnotation(fqRolesAllowed) ?: sysCls.getAnyAnnotation(fqRolesAllowed)
        val roles = rolesAnn?.let { extractRoles(it) }.orEmpty()
        val hasPerm = permAnn != null || roles.isNotEmpty()
        if (permAnn != null) {
            val pExpr = permAnn.strArg(0) ?: ""
            val rawPName = permAnn.strArg(1).takeUnless { it.isNullOrBlank() }
                ?: "P_${toSnake(sysName).uppercase()}_${toSnake(actMethodName).uppercase()}"
            val pName = uniqueName(rawPName, seenPermissions)
            val pNames = (listOf("actor") + regParams.map { toSnake(it.name.asString()) }).joinToString(", ")
            sb.appendLine("permission $pName on $actName($pNames) {")
            sb.appendLine("    $pExpr")
            sb.appendLine("}")
            sb.appendLine()
        } else if (roles.isNotEmpty()) {
            val rawPName = "P_${toSnake(sysName).uppercase()}_${toSnake(actMethodName).uppercase()}"
            val pName = uniqueName(rawPName, seenPermissions)
            val pNames = (listOf("actor") + regParams.map { toSnake(it.name.asString()) }).joinToString(", ")
            val pExpr = roles.joinToString(" or ") { "actor in $it" }
            sb.appendLine("permission $pName on $actName($pNames) {")
            sb.appendLine("    $pExpr")
            sb.appendLine("}")
            sb.appendLine()
        }

        val retType = mapReturnType(fn.returnType)
        val retClause = retType?.let { " -> $it" }.orEmpty()
        val clauses = mutableListOf<String>()
        if (idemBy.isNotEmpty()) clauses.add("idempotent by(${toSnake(idemBy)})")
        if (bestEffort) clauses.add("best_effort")
        if (timeout.isNotEmpty()) clauses.add("timeout $timeout")
        if (http.isNotEmpty()) {
            val parts = http.trim().split(" ", limit = 2)
            if (parts.size == 2) {
                val pathSnake = parts[1].replace(Regex("\\{([A-Za-z0-9_]+)\\}")) { m ->
                    "{${toSnake(m.groupValues[1])}}"
                }
                val routeKey = "${parts[0].uppercase()} $pathSnake"
                if (seenRoutes.add(routeKey)) {
                    clauses.add("http ${parts[0].uppercase()} \"$pathSnake\"")
                }
            }
        }
        if (faults.isNotEmpty()) {
            clauses.add("faults { ${faults.joinToString(", ")} }")
        }
        val clauseStr = if (clauses.isEmpty()) "" else " " + clauses.joinToString(" ")

        sb.appendLine("action $actName($params)$retClause$clauseStr {")
        val hasResParam = regParams.any { isResourceType(it.type) }
        val isGet = http.trim().uppercase().startsWith("GET ")
        if (hasPerm) sb.appendLine("    on Unauthorized")
        if (hasResParam) sb.appendLine("    on NotFound")
        if (!isExternal && !isGet) {
            sb.appendLine("    on InvalidState")
            sb.appendLine("    on RuleViolation")
            sb.appendLine("    on ConcurrencyConflict")
        }
        if (idemBy.isNotEmpty()) sb.appendLine("    on DuplicateRequest")
        for (f in faults) sb.appendLine("    on $f")
        sb.appendLine("    on ResourceUnavailable")
        sb.appendLine("    on Timeout")

        val ctx = EmitContext(
            scope = regParams.map { toSnake(it.name.asString()) }.toMutableSet(),
            expectedReturn = retType,
        )
        val isTransactional = !isExternal && !isGet && (fn.hasAnyAnnotation(fqTransactional) || sysCls.hasAnyAnnotation(fqTransactional))
        val bodyLines = StringBuilder()
        if (!isExternal) {
            if (isTransactional && !bodyContainsExplicitTx(fn.body)) {
                emitTransactionalBody(fn, actMethodName, "        ", bodyLines, ctx)
            } else {
                emitBodyStmts(fn.body, "        ", bodyLines, ctx)
            }
        }
        if (bodyLines.isEmpty()) {
            sb.appendLine("    on Ok")
        } else {
            sb.appendLine("    on Ok {")
            sb.append(bodyLines)
            sb.appendLine("    }")
        }
        sb.appendLine("}")
        sb.appendLine()
    }

    private fun bodyContainsExplicitTx(body: IrBody?): Boolean {
        if (body == null) return false
        var found = false
        body.acceptChildrenVoid(object : IrVisitorVoid() {
            override fun visitElement(element: org.jetbrains.kotlin.ir.IrElement) {
                if (!found) element.acceptChildrenVoid(this)
            }
            override fun visitCall(expression: IrCall) {
                if (expression.symbol.owner.name.asString() == "tx") found = true
                super.visitCall(expression)
            }
        })
        return found
    }

    private fun isExternalSystemCall(call: IrCall): Boolean {
        val parentCls = call.symbol.owner.parent as? IrClass ?: return false
        return fqKey(parentCls) in externalSystemFqs
    }

    private fun emitDirectExternalCall(
        call: IrCall,
        varName: String?,
        indent: String,
        sb: StringBuilder,
        ctx: EmitContext,
    ) {
        val ownerFn = call.symbol.owner
        val ownerCls = ownerFn.parentAsClass
        val sysName = systemByFq[fqKey(ownerCls)] ?: ownerCls.name.asString()
        val actMethod = actionNameByFn[ownerFn] ?: toPascal(ownerFn.name.asString())
        val callee = "$sysName.$actMethod"
        val rawArgs = call.regArgs()
        val expectedParamCount = ownerFn.regularParams().size
        val args = rawArgs.mapNotNull { it?.let { e -> emitExpr(e, ctx.scope) } }
        // Only emit if all arguments lowered cleanly without undefined identifiers
        if (args.size != expectedParamCount) return

        val retryAnn = ownerFn.getAnnotation(fqMnRetryable) ?: ownerCls.getAnnotation(fqMnRetryable)
        val retries = retryAnn?.strArgByName("attempts")?.toIntOrNull() ?: 0
        val retryStr = if (retries > 0) " retries $retries" else ""
        val calleeHasReturn = mapReturnType(ownerFn.returnType) != null
        val prefix = if (varName != null && calleeHasReturn) {
            ctx.scope.add(varName)
            "let $varName = "
        } else {
            ""
        }
        sb.appendLine("$indent${prefix}call $callee(${args.joinToString(", ")})$retryStr")
    }

    private fun unwrapCoroutineScopeStmts(stmts: List<IrStatement>): List<IrStatement> {
        if (stmts.size == 1) {
            val single = stmts[0]
            val call = when {
                single is IrReturn && single.value is IrCall -> single.value as IrCall
                single is IrCall -> single
                else -> null
            }
            if (call != null && call.symbol.owner.name.asString() in coroutineScopeFns) {
                val lambda = call.regArgs().filterIsInstance<IrFunctionExpression>().lastOrNull()
                val innerBlk = lambda?.function?.body as? IrBlockBody
                if (innerBlk != null) return unwrapCoroutineScopeStmts(innerBlk.statements)
            }
        }
        return stmts
    }

    private fun emitTransactionalBody(
        fn: IrSimpleFunction,
        txLabel: String,
        indent: String,
        sb: StringBuilder,
        ctx: EmitContext,
    ) {
        val block = fn.body as? IrBlockBody ?: return
        val resParamNames = fn.regularParams()
            .filter { isResourceType(it.type) }
            .map { toSnake(it.name.asString()) }

        // Unwrap top-level coroutineScope / withContext / withTimeout if present
        val stmts = unwrapCoroutineScopeStmts(block.statements)
        val trailingReturn = stmts.lastOrNull() as? IrReturn
        val retVal = trailingReturn?.value
        val isValueReturn = retVal != null && !(retVal is IrGetObjectValue && retVal.symbol.owner.name.asString() == "Unit")
        val bodyStmts = if (isValueReturn) stmts.dropLast(1) else stmts

        // Keep leading external network calls outside the DB transaction
        val preTxCalls = mutableListOf<IrStatement>()
        val txStmts = mutableListOf<IrStatement>()
        var inTx = false
        for (st in bodyStmts) {
            val isExtCall = (st is IrCall && isExternalSystemCall(st)) ||
                (st is IrVariable && st.initializer is IrCall && isExternalSystemCall(st.initializer as IrCall))
            if (!inTx && isExtCall) {
                preTxCalls.add(st)
            } else {
                inTx = true
                txStmts.add(st)
            }
        }

        for (st in preTxCalls) {
            emitStmt(st, indent, sb, ctx)
        }
        val inner = StringBuilder()
        for (st in txStmts) {
            emitStmt(st, "$indent    ", inner, ctx)
        }
        if (inner.isNotEmpty()) {
            val lockClause = if (resParamNames.isEmpty()) "" else " locks(${resParamNames.joinToString(", ")})"
            sb.appendLine("${indent}tx \"$txLabel\"$lockClause {")
            sb.append(inner)
            sb.appendLine("$indent}")
        }
        if (trailingReturn != null && isValueReturn) {
            emitStmt(trailingReturn, indent, sb, ctx)
        }
    }

    private fun emitEvent(sysName: String, fn: IrSimpleFunction, sb: StringBuilder) {
        val ann = fn.getAnnotation(fqEvent)!!
        val evName = ann.strArg(0).takeUnless { it.isNullOrBlank() } ?: toPascal(fn.name.asString())
        val idem = ann.boolArg(1) ?: true
        val onState = ann.strArg(2).orEmpty()
        val allStates = ann.strArrayArg(3)

        val regParams = fn.regularParams()
        val params = regParams.joinToString(", ") { p ->
            "${toSnake(p.name.asString())}: ${mapParamType(p.type)}"
        }
        val idemStr = if (idem) " idempotent" else ""
        sb.appendLine("event $sysName.$evName($params)$idemStr {")
        val states = if (allStates.isNotEmpty()) allStates else listOf(onState).filter { it.isNotEmpty() }
        val ctx = EmitContext(
            scope = regParams.map { toSnake(it.name.asString()) }.toMutableSet(),
            expectedReturn = null,
        )
        for (st in states) {
            if (st == onState) {
                sb.appendLine("    on $st {")
                emitBodyStmts(fn.body, "        ", sb, ctx)
                sb.appendLine("    }")
            } else {
                sb.appendLine("    on $st")
            }
        }
        sb.appendLine("}")
        sb.appendLine()
    }

    private fun emitBodyStmts(body: IrBody?, indent: String, sb: StringBuilder, ctx: EmitContext) {
        val block = body as? IrBlockBody ?: return
        for (st in block.statements) {
            emitStmt(st, indent, sb, ctx)
        }
    }

    private fun emitStmt(st: IrStatement, indent: String, sb: StringBuilder, ctx: EmitContext) {
        when (st) {
            is IrBlock -> {
                for (s in st.statements) emitStmt(s, indent, sb, ctx)
            }
            is IrReturn -> {
                val v = st.value
                if (v is IrGetObjectValue && v.symbol.owner.name.asString() == "Unit") return
                if (v is IrCall) {
                    val cname = v.symbol.owner.name.asString()
                    if (cname == "queryList") {
                        emitReturnQuery(v, indent, sb, ctx)
                        return
                    }
                    // Unwrap `return coroutineScope { ... }` / `return withContext(...) { ... }` / `return withTimeout(...) { ... }`
                    if (cname in coroutineScopeFns) {
                        val lambda = v.regArgs().filterIsInstance<IrFunctionExpression>().lastOrNull()
                        if (lambda != null) {
                            emitBodyStmts(lambda.function.body, indent, sb, ctx)
                            return
                        }
                    }
                }
                val expected = ctx.expectedReturn ?: return
                if (expected.startsWith("list<")) return
                val exprStr = emitExpr(v, ctx.scope) ?: return
                sb.appendLine("${indent}return $exprStr")
            }
            is IrVariable -> {
                val vname = toSnake(st.name.asString())
                val init = st.initializer ?: return
                if (init is IrCall) {
                    val cname = init.symbol.owner.name.asString()
                    if (cname == "create") {
                        emitCreate(init, vname, indent, sb, ctx)
                        return
                    }
                    if (cname == "call" || cname == "tryCall") {
                        emitDslCall(init, vname, cname == "tryCall", indent, sb, ctx)
                        return
                    }
                    if (isExternalSystemCall(init)) {
                        emitDirectExternalCall(init, vname, indent, sb, ctx)
                        return
                    }
                } else if (init is IrConstructorCall) {
                    val cls = init.symbol.owner.parentAsClass
                    val resName = resourceByFq[fqKey(cls)]
                    if (resName != null) {
                        emitCtorCreate(init, resName, vname, indent, sb, ctx)
                        return
                    }
                }
            }
            is IrSetValue -> {
                val vname = toSnake(st.symbol.owner.name.asString())
                val rhs = st.value
                if (rhs is IrCall) {
                    val cname = rhs.symbol.owner.name.asString()
                    if (cname == "create") {
                        emitCreate(rhs, vname, indent, sb, ctx)
                        return
                    }
                    if (cname == "call" || cname == "tryCall") {
                        emitDslCall(rhs, vname, cname == "tryCall", indent, sb, ctx)
                        return
                    }
                } else if (rhs is IrConstructorCall) {
                    val cls = rhs.symbol.owner.parentAsClass
                    val resName = resourceByFq[fqKey(cls)]
                    if (resName != null) {
                        emitCtorCreate(rhs, resName, vname, indent, sb, ctx)
                        return
                    }
                }
            }
            is IrCall -> {
                val fnName = st.symbol.owner.name.asString()
                // Property setter `obj.field = value`
                if (fnName.startsWith("<set-") && fnName.endsWith(">")) {
                    val propName = fnName.removePrefix("<set-").removeSuffix(">")
                    val recv = st.dispatchReceiver?.let { emitExpr(it, ctx.scope) } ?: return
                    val rhs = st.regArg(0) ?: return
                    val fieldBspec = toSnake(propName)
                    val rhsStr = if (fieldBspec == "state" && rhs is IrConst && rhs.value is String) {
                        rhs.value as String
                    } else {
                        emitExpr(rhs, ctx.scope) ?: return
                    }
                    sb.appendLine("$indent$recv.$fieldBspec = $rhsStr")
                    return
                }
                when (fnName) {
                    "tx" -> emitTx(st, indent, sb, ctx)
                    "assume", "require", "check" -> {
                        val cond = st.regArg(0) ?: return
                        val condStr = emitExpr(cond, ctx.scope) ?: return
                        sb.appendLine("${indent}assume $condStr")
                    }
                    "create" -> emitCreate(st, null, indent, sb, ctx)
                    "spawn" -> emitSpawn(st, indent, sb, ctx)
                    "call" -> emitDslCall(st, null, false, indent, sb, ctx)
                    "tryCall" -> emitDslCall(st, null, true, indent, sb, ctx)
                    in coroutineScopeFns -> {
                        val lambda = st.regArgs().filterIsInstance<IrFunctionExpression>().lastOrNull()
                        if (lambda != null) emitBodyStmts(lambda.function.body, indent, sb, ctx)
                    }
                    else -> {
                        if (isExternalSystemCall(st)) {
                            emitDirectExternalCall(st, null, indent, sb, ctx)
                        } else {
                            val helper = helperFns[fnName]
                            if (helper != null) {
                                val (hname, expectedArgs) = helper
                                val args = st.regArgs().mapNotNull { it?.let { e -> emitExpr(e, ctx.scope) } }
                                if (args.size == expectedArgs) {
                                    sb.appendLine("$indent$hname(${args.joinToString(", ")})")
                                }
                            }
                        }
                    }
                }
            }
            is IrWhen -> {
                emitWhen(st, indent, sb, ctx)
            }
            else -> {}
        }
    }

    private fun emitTx(call: IrCall, indent: String, sb: StringBuilder, ctx: EmitContext) {
        val label = (call.regArg(0) as? IrConst)?.value as? String ?: "Tx"
        val locksExpr = call.regArg(1)
        val lockNames = extractLockNames(locksExpr, ctx.scope)
        val lockClause = if (lockNames.isEmpty()) "" else " locks(${lockNames.joinToString(", ")})"
        sb.appendLine("${indent}tx \"$label\"$lockClause {")
        val lambda = call.regArg(2) as? IrFunctionExpression
        emitBodyStmts(lambda?.function?.body, "$indent    ", sb, ctx)
        sb.appendLine("$indent}")
    }

    private fun extractLockNames(expr: IrExpression?, scope: Set<String>): List<String> {
        if (expr !is IrCall || expr.symbol.owner.name.asString() != "locks") return emptyList()
        val vararg = expr.regArg(0) as? IrVararg ?: return emptyList()
        return vararg.elements.mapNotNull { el ->
            when (el) {
                is IrExpression -> emitExpr(el, scope)
                else -> null
            }
        }
    }

    private fun emitCreate(call: IrCall, varName: String?, indent: String, sb: StringBuilder, ctx: EmitContext) {
        val resCls = call.typeArguments.getOrNull(0)?.classOrNull?.owner ?: return
        val resType = resourceByFq[fqKey(resCls)] ?: resCls.name.asString()
        val vararg = call.regArg(0) as? IrVararg
        val fields = extractPairs(vararg, ctx.scope)
        val prefix = if (varName != null) {
            ctx.scope.add(varName)
            "let $varName = "
        } else {
            ""
        }
        sb.appendLine("${indent}${prefix}create $resType {")
        for ((i, kv) in fields.withIndex()) {
            val comma = if (i + 1 < fields.size) "," else ""
            sb.appendLine("$indent    ${kv.first}: ${kv.second}$comma")
        }
        sb.appendLine("$indent}")
    }

    private fun emitCtorCreate(
        ctor: IrConstructorCall,
        resType: String,
        varName: String?,
        indent: String,
        sb: StringBuilder,
        ctx: EmitContext,
    ) {
        val ctorDecl = ctor.symbol.owner
        val cls = ctorDecl.parentAsClass
        val propByName = cls.properties.associateBy { it.name.asString() }
        val fields = mutableListOf<Pair<String, String>>()
        for ((idx, param) in ctorDecl.parameters.withIndex()) {
            if (param.kind != IrParameterKind.Regular) continue
            val rawName = param.name.asString()
            val prop = propByName[rawName]
            val targets = listOfNotNull(param, prop, prop?.backingField)
            if (targets.any { it.hasAnyAnnotation(fqId) || it.hasAnyAnnotation(fqVersion) || it.hasAnyAnnotation(fqTransient) }) {
                continue
            }
            val arg = ctor.arguments.getOrNull(idx) ?: param.defaultValue?.expression ?: continue
            val fk = toSnake(rawName)
            val fv = if (fk == "state" && arg is IrConst && arg.value is String) {
                arg.value as String
            } else {
                emitExpr(arg, ctx.scope) ?: continue
            }
            fields.add(fk to fv)
        }
        val prefix = if (varName != null) {
            ctx.scope.add(varName)
            "let $varName = "
        } else {
            ""
        }
        sb.appendLine("${indent}${prefix}create $resType {")
        for ((i, kv) in fields.withIndex()) {
            val comma = if (i + 1 < fields.size) "," else ""
            sb.appendLine("$indent    ${kv.first}: ${kv.second}$comma")
        }
        sb.appendLine("$indent}")
    }

    private fun emitReturnQuery(call: IrCall, indent: String, sb: StringBuilder, ctx: EmitContext) {
        val resCls = call.typeArguments.getOrNull(0)?.classOrNull?.owner ?: return
        val resType = resourceByFq[fqKey(resCls)] ?: resCls.name.asString()
        if (ctx.expectedReturn != "list<$resType>") return
        val vararg = call.regArg(0) as? IrVararg
        val filters = extractPairs(vararg, ctx.scope)
        if (filters.isEmpty()) {
            sb.appendLine("${indent}return query $resType")
        } else {
            val fstr = filters.joinToString(", ") { "${it.first} == ${it.second}" }
            sb.appendLine("${indent}return query $resType by($fstr)")
        }
    }

    private fun extractPairs(vararg: IrVararg?, scope: Set<String>): List<Pair<String, String>> {
        if (vararg == null) return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        for (el in vararg.elements) {
            val pairCall = el as? IrCall ?: continue
            // `"field" to value` (kotlin.to)
            if (pairCall.symbol.owner.name.asString() == "to") {
                val k = (pairCall.extRecv() as? IrConst)?.value as? String ?: continue
                val v = pairCall.regArg(0) ?: continue
                val fk = toSnake(k)
                val fv = if (fk == "state" && v is IrConst && v.value is String) {
                    v.value as String
                } else {
                    emitExpr(v, scope) ?: continue
                }
                out.add(fk to fv)
            }
        }
        return out
    }

    private fun emitSpawn(call: IrCall, indent: String, sb: StringBuilder, ctx: EmitContext) {
        val evName = (call.regArg(0) as? IrConst)?.value as? String ?: return
        val vararg = call.regArg(1) as? IrVararg
        val args = vararg?.elements?.mapNotNull { (it as? IrExpression)?.let { e -> emitExpr(e, ctx.scope) } }.orEmpty()
        sb.appendLine("${indent}spawn $evName(${args.joinToString(", ")})")
    }

    private fun emitDslCall(
        call: IrCall,
        varName: String?,
        bestEffort: Boolean,
        indent: String,
        sb: StringBuilder,
        ctx: EmitContext,
    ) {
        val retries = if (!bestEffort) ((call.regArg(0) as? IrConst)?.value as? Int ?: 0) else 0
        val onErrorExpr = if (!bestEffort) call.regArg(1) as? IrFunctionExpression else null
        val blockIdx = if (bestEffort) 0 else 2
        val blockLambda = call.regArg(blockIdx) as? IrFunctionExpression ?: return
        val innerCall = findInnerCall(blockLambda.function.body) ?: return

        val ownerFn = innerCall.symbol.owner
        val ownerCls = ownerFn.parentAsClass
        val sysName = systemByFq[fqKey(ownerCls)] ?: ownerCls.name.asString()
        val actMethod = actionNameByFn[ownerFn] ?: toPascal(ownerFn.name.asString())
        val callee = "$sysName.$actMethod"
        val args = innerCall.regArgs().mapNotNull { it?.let { e -> emitExpr(e, ctx.scope) } }
        if (args.size != ownerFn.regularParams().size) return

        val calleeHasReturn = mapReturnType(ownerFn.returnType) != null
        val prefix = if (varName != null && calleeHasReturn) {
            ctx.scope.add(varName)
            "let $varName = "
        } else {
            ""
        }
        val tryPfx = if (bestEffort) "try " else ""
        val retryStr = if (retries > 0) " retries $retries" else ""

        val handlers = extractCallHandlers(onErrorExpr)
        if (handlers.isEmpty()) {
            sb.appendLine("$indent$prefix${tryPfx}call $callee(${args.joinToString(", ")})$retryStr")
        } else {
            sb.appendLine("$indent$prefix${tryPfx}call $callee(${args.joinToString(", ")})$retryStr {")
            for ((cat, hBody) in handlers) {
                sb.appendLine("$indent    on $cat {")
                emitBodyStmts(hBody, "$indent        ", sb, ctx)
                sb.appendLine("$indent    }")
            }
            sb.appendLine("$indent}")
        }
    }

    private fun findInnerCall(body: IrBody?): IrCall? {
        val blk = body as? IrBlockBody ?: return null
        for (st in blk.statements) {
            if (st is IrReturn && st.value is IrCall) return st.value as IrCall
            if (st is IrCall) return st
        }
        return null
    }

    private fun extractCallHandlers(onError: IrFunctionExpression?): List<Pair<String, IrBody?>> {
        val blk = onError?.function?.body as? IrBlockBody ?: return emptyList()
        val out = mutableListOf<Pair<String, IrBody?>>()
        for (st in blk.statements) {
            if (st is IrCall && st.symbol.owner.name.asString() == "on") {
                val cat = (st.regArg(0) as? IrConst)?.value as? String ?: continue
                val hLambda = st.regArg(1) as? IrFunctionExpression
                out.add(cat to hLambda?.function?.body)
            }
        }
        return out
    }

    private fun emitWhen(whenExpr: IrWhen, indent: String, sb: StringBuilder, ctx: EmitContext) {
        val branches = whenExpr.branches
        if (branches.isEmpty()) return
        val first = branches[0]
        val condStr = emitExpr(first.condition, ctx.scope) ?: return
        val thenBuf = StringBuilder()
        emitStmt(first.result, "$indent    ", thenBuf, ctx)
        val elseBuf = StringBuilder()
        if (branches.size > 1 && branches[1].result !is IrGetObjectValue) {
            emitStmt(branches[1].result, "$indent    ", elseBuf, ctx)
        }
        if (thenBuf.isEmpty() && elseBuf.isEmpty()) return
        sb.appendLine("${indent}if $condStr {")
        sb.append(thenBuf)
        if (elseBuf.isNotEmpty()) {
            sb.appendLine("$indent} else {")
            sb.append(elseBuf)
        }
        sb.appendLine("$indent}")
    }

    private fun emitExpr(expr: IrExpression, scope: Set<String>): String? {
        return when (expr) {
            is IrConst -> when (val v = expr.value) {
                is Int, is Long, is Boolean -> v.toString()
                else -> null
            }
            is IrGetEnumValue -> expr.symbol.owner.name.asString()
            is IrGetValue -> {
                val name = toSnake(expr.symbol.owner.name.asString())
                if (name in scope) name else null
            }
            is IrGetField -> {
                val recvExpr = expr.receiver ?: return null
                val recv = emitExpr(recvExpr, scope) ?: return null
                "$recv.${toSnake(expr.symbol.owner.name.asString())}"
            }
            is IrCall -> {
                val name = expr.symbol.owner.name.asString()
                if (name.startsWith("<get-") && name.endsWith(">")) {
                    val prop = toSnake(name.removePrefix("<get-").removeSuffix(">"))
                    val recvExpr = expr.dispatchReceiver ?: return null
                    val recv = emitExpr(recvExpr, scope) ?: return null
                    return "$recv.$prop"
                }
                when (name) {
                    "EQEQ" -> {
                        val l = expr.regArg(0) ?: return null
                        val r = expr.regArg(1) ?: return null
                        val ls = emitExpr(l, scope) ?: return null
                        val rs = if (ls.endsWith(".state") && r is IrConst && r.value is String) {
                            r.value as String
                        } else {
                            emitExpr(r, scope) ?: return null
                        }
                        "$ls == $rs"
                    }
                    "less" -> {
                        val l = expr.regArg(0)?.let { emitExpr(it, scope) } ?: return null
                        val r = expr.regArg(1)?.let { emitExpr(it, scope) } ?: return null
                        "$l < $r"
                    }
                    "lessOrEqual" -> {
                        val l = expr.regArg(0)?.let { emitExpr(it, scope) } ?: return null
                        val r = expr.regArg(1)?.let { emitExpr(it, scope) } ?: return null
                        "$l <= $r"
                    }
                    "greater" -> {
                        val l = expr.regArg(0)?.let { emitExpr(it, scope) } ?: return null
                        val r = expr.regArg(1)?.let { emitExpr(it, scope) } ?: return null
                        "$l > $r"
                    }
                    "greaterOrEqual" -> {
                        val l = expr.regArg(0)?.let { emitExpr(it, scope) } ?: return null
                        val r = expr.regArg(1)?.let { emitExpr(it, scope) } ?: return null
                        "$l >= $r"
                    }
                    "not" -> {
                        val recv = expr.dispatchReceiver ?: expr.regArg(0) ?: return null
                        if (recv is IrCall && recv.symbol.owner.name.asString() == "EQEQ") {
                            val l = recv.regArg(0)?.let { emitExpr(it, scope) } ?: return null
                            val r = recv.regArg(1)?.let { emitExpr(it, scope) } ?: return null
                            "$l != $r"
                        } else {
                            val inner = emitExpr(recv, scope) ?: return null
                            "!$inner"
                        }
                    }
                    "plus" -> {
                        val l = expr.dispatchReceiver?.let { emitExpr(it, scope) } ?: return null
                        val r = expr.regArg(0)?.let { emitExpr(it, scope) } ?: return null
                        "$l + $r"
                    }
                    "minus" -> {
                        val l = expr.dispatchReceiver?.let { emitExpr(it, scope) } ?: return null
                        val r = expr.regArg(0)?.let { emitExpr(it, scope) } ?: return null
                        "$l - $r"
                    }
                    "times" -> {
                        val l = expr.dispatchReceiver?.let { emitExpr(it, scope) } ?: return null
                        val r = expr.regArg(0)?.let { emitExpr(it, scope) } ?: return null
                        "$l * $r"
                    }
                    else -> null
                }
            }
            is IrWhen -> {
                // Kotlin compiles `a && b` into `if (a) b else false` and `a || b` into `if (a) true else b`
                if (expr.origin == IrStatementOrigin.ANDAND && expr.branches.size == 2) {
                    val l = emitExpr(expr.branches[0].condition, scope) ?: return null
                    val r = emitExpr(expr.branches[0].result, scope) ?: return null
                    "($l and $r)"
                } else if (expr.origin == IrStatementOrigin.OROR && expr.branches.size == 2) {
                    val l = emitExpr(expr.branches[0].condition, scope) ?: return null
                    val r = emitExpr(expr.branches[1].result, scope) ?: return null
                    "($l or $r)"
                } else {
                    null
                }
            }
            is IrTypeOperatorCall -> emitExpr(expr.argument, scope)
            else -> null
        }
    }

    private fun isResourceType(type: IrType): Boolean {
        val cls = type.classOrNull?.owner ?: return false
        return fqKey(cls) in resourceByFq
    }

    private fun mapFieldType(type: IrType?, isPii: Boolean): String {
        val piiPfx = if (isPii) "pii " else ""
        val cls = type?.classOrNull?.owner ?: return "${piiPfx}int"
        val resName = resourceByFq[fqKey(cls)]
        if (resName != null) return "${piiPfx}ref $resName"
        return when (cls.name.asString()) {
            "Int", "Long" -> "${piiPfx}int"
            "Boolean" -> "${piiPfx}bool"
            "String" -> "${piiPfx}string"
            else -> "${piiPfx}string"
        }
    }

    private fun mapParamType(type: IrType): String {
        val cls = type.classOrNull?.owner ?: return "int"
        val resName = resourceByFq[fqKey(cls)]
        if (resName != null) return resName
        return when (cls.name.asString()) {
            "Int", "Long" -> "int"
            "Boolean" -> "bool"
            "String" -> "string"
            else -> "string"
        }
    }

    private fun mapReturnType(type: IrType): String? {
        val cls = type.classOrNull?.owner ?: return null
        val cname = cls.name.asString()
        if (cname == "Unit" || cname == "Void" || cname == "Nothing") return null
        if (cname in wrapperReturnTypes) {
            val inner = (type as? IrSimpleType)?.arguments?.firstOrNull()?.typeOrNull ?: return null
            return mapReturnType(inner)
        }
        if (cname in listReturnTypes) {
            val elemCls = (type as? IrSimpleType)?.arguments?.firstOrNull()?.typeOrNull?.classOrNull?.owner
            val resName = elemCls?.let { resourceByFq[fqKey(it)] }
            return resName?.let { "list<$it>" }
        }
        val resName = resourceByFq[fqKey(cls)]
        if (resName != null) return resName
        return when (cname) {
            "Int", "Long" -> "int"
            "Boolean" -> "bool"
            "String" -> "string"
            else -> null
        }
    }

    private fun IrFunction.regularParams(): List<IrValueParameter> =
        parameters.filter { it.kind == IrParameterKind.Regular }

    private fun IrCall.regArgs(): List<IrExpression?> =
        symbol.owner.parameters.withIndex()
            .filter { it.value.kind == IrParameterKind.Regular }
            .map { arguments.getOrNull(it.index) }

    private fun IrCall.regArg(index: Int): IrExpression? =
        regArgs().getOrNull(index)

    private fun IrCall.extRecv(): IrExpression? {
        val idx = symbol.owner.parameters.indexOfFirst { it.kind == IrParameterKind.ExtensionReceiver }
        return if (idx >= 0) arguments.getOrNull(idx) else null
    }

    private fun IrAnnotationContainer.hasAnyAnnotation(fqs: List<FqName>): Boolean =
        fqs.any { hasAnnotation(it) }

    private fun IrAnnotationContainer.getAnyAnnotation(fqs: List<FqName>): IrConstructorCall? =
        fqs.firstNotNullOfOrNull { getAnnotation(it) }

    private fun IrClass.annotationsNamed(fq: FqName): List<IrConstructorCall> =
        annotations.filter { it.symbol.owner.parentAsClass.fqNameWhenAvailable == fq }

    private fun IrConstructorCall.argByName(name: String): IrExpression? {
        val idx = symbol.owner.parameters.indexOfFirst { it.name.asString() == name }
        return if (idx >= 0) arguments.getOrNull(idx) else null
    }

    private fun IrConstructorCall.strArgByName(name: String): String? =
        (argByName(name) as? IrConst)?.value as? String

    private fun IrConstructorCall.strArrayArgByName(name: String): List<String> {
        val v = argByName(name) as? IrVararg ?: return emptyList()
        return v.elements.mapNotNull { (it as? IrConst)?.value as? String }
    }

    private fun IrConstructorCall.strArg(index: Int): String? =
        (arguments.getOrNull(index) as? IrConst)?.value as? String

    private fun IrConstructorCall.boolArg(index: Int): Boolean? =
        (arguments.getOrNull(index) as? IrConst)?.value as? Boolean

    private fun IrConstructorCall.strArrayArg(index: Int): List<String> {
        val v = arguments.getOrNull(index) as? IrVararg ?: return emptyList()
        return v.elements.mapNotNull { (it as? IrConst)?.value as? String }
    }

    private fun toSnake(s: String): String {
        val out = StringBuilder()
        for ((i, ch) in s.withIndex()) {
            if (ch.isUpperCase() && i > 0) out.append('_')
            out.append(ch.lowercaseChar())
        }
        return out.toString()
    }

    private fun toPascal(s: String): String =
        s.replaceFirstChar { it.uppercaseChar() }
}
