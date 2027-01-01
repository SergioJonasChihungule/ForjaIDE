package pt.forja.core

/** Tipo de ficheiro XML do Android, pela pasta onde está. */
enum class XmlKind { MANIFEST, LAYOUT, VALUES, DRAWABLE, COLOR, MENU, ANIM, ANIMATOR, FONT, NAVIGATION, TRANSITION, MIPMAP, XML, OTHER;
    companion object {
        fun of(path: String): XmlKind {
            if (path.endsWith("AndroidManifest.xml")) return MANIFEST
            val p = path.split('/'); val dir = p.getOrNull(p.size - 2)?.substringBefore('-') ?: return OTHER
            if (p.getOrNull(p.size - 3) != "res") return OTHER
            return when (dir) { "interpolator" -> ANIM; "raw" -> OTHER; else -> entries.firstOrNull { it.name.equals(dir, true) } ?: OTHER }
        }
    }
}

/** O que cada ficheiro pode ter. Os atributos vêm do catálogo; aqui só está a que grupo do catálogo corresponde cada elemento. */
internal object XmlSchema {
    private fun w(s: String) = s.trim().split(Regex("\\s+"))
    private fun table(s: String): Map<String, List<String>> = s.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }.associate { it.substringBefore(':').trim() to w(it.substringAfter(':')) }

    const val ANDROID = "http://schemas.android.com/apk/res/android"
    val SPACES = mapOf("android" to ANDROID, "app" to "http://schemas.android.com/apk/res-auto", "tools" to "http://schemas.android.com/tools")

    private val SHAPES = "shape selector layer-list ripple vector animated-vector animated-selector level-list transition animation-list inset clip scale rotate animated-rotate bitmap nine-patch color adaptive-icon"
    private val INTENT = "action category data"
    private val INTERPOLATORS = "accelerateInterpolator decelerateInterpolator accelerateDecelerateInterpolator anticipateInterpolator overshootInterpolator anticipateOvershootInterpolator bounceInterpolator cycleInterpolator linearInterpolator pathInterpolator"
    private val TRANSITIONS = "transitionSet autoTransition fade slide explode changeBounds changeTransform changeClipBounds changeImageTransform"

    /** Elementos que cabem dentro de cada um. `^` é a raiz do ficheiro. */
    private val CHILDREN: Map<XmlKind, Map<String, List<String>>> = mapOf(
        XmlKind.MANIFEST to table("""
            ^: manifest
            manifest: application uses-permission uses-feature queries permission uses-sdk supports-screens uses-configuration uses-permission-sdk-23 permission-group permission-tree instrumentation compatible-screens supports-gl-texture
            application: activity service receiver provider meta-data activity-alias uses-library uses-native-library profileable property
            activity: intent-filter meta-data layout property
            activity-alias: intent-filter meta-data property
            service: intent-filter meta-data property
            receiver: intent-filter meta-data property
            provider: intent-filter meta-data grant-uri-permission path-permission property
            intent-filter: $INTENT
            queries: intent package provider
            intent: $INTENT
            compatible-screens: screen
        """),
        XmlKind.VALUES to table("""
            ^: resources
            resources: string color dimen style bool integer string-array plurals integer-array array item drawable attr declare-styleable fraction eat-comment
            style: item
            string-array: item
            integer-array: item
            array: item
            plurals: item
            declare-styleable: attr
            attr: enum flag
            string: b i u xliff:g
        """),
        XmlKind.DRAWABLE to table("""
            ^: $SHAPES
            shape: solid corners stroke gradient padding size
            selector: item
            layer-list: item
            ripple: item
            level-list: item
            transition: item
            animation-list: item
            animated-selector: item transition
            item: $SHAPES
            inset: $SHAPES
            clip: $SHAPES
            scale: $SHAPES
            rotate: $SHAPES
            vector: path group clip-path
            group: path group clip-path
            path: aapt:attr
            animated-vector: target aapt:attr
            adaptive-icon: background foreground monochrome
            background: $SHAPES
            foreground: $SHAPES
            monochrome: $SHAPES
        """),
        XmlKind.MIPMAP to table("""
            ^: adaptive-icon bitmap
            adaptive-icon: background foreground monochrome
        """),
        XmlKind.COLOR to table("""
            ^: selector gradient
            selector: item
            gradient: item
        """),
        XmlKind.MENU to table("""
            ^: menu
            menu: item group
            group: item
            item: menu
        """),
        XmlKind.ANIM to table("""
            ^: set alpha translate scale rotate extend layoutAnimation gridLayoutAnimation $INTERPOLATORS
            set: alpha translate scale rotate set extend
        """),
        XmlKind.ANIMATOR to table("""
            ^: set objectAnimator animator selector
            set: objectAnimator animator set
            selector: item
            item: set objectAnimator
            objectAnimator: propertyValuesHolder
            animator: propertyValuesHolder
            propertyValuesHolder: keyframe
        """),
        XmlKind.FONT to table("""
            ^: font-family
            font-family: font
        """),
        XmlKind.NAVIGATION to table("""
            ^: navigation
            navigation: fragment activity dialog navigation include action argument deepLink
            fragment: action argument deepLink
            dialog: action argument deepLink
            activity: argument deepLink
            action: argument
        """),
        XmlKind.TRANSITION to table("""
            ^: $TRANSITIONS transitionManager
            transitionSet: $TRANSITIONS targets
            transitionManager: transition
            targets: target
        """ + w(TRANSITIONS).drop(1).joinToString("") { "\n$it: targets" }),
        XmlKind.XML to table("""
            ^: network-security-config paths appwidget-provider locale-config shortcuts searchable accessibility-service full-backup-content data-extraction-rules PreferenceScreen
            network-security-config: base-config domain-config debug-overrides
            base-config: trust-anchors
            domain-config: domain trust-anchors pin-set domain-config
            debug-overrides: trust-anchors
            trust-anchors: certificates
            pin-set: pin
            paths: files-path cache-path external-path external-files-path external-cache-path external-media-path root-path
            locale-config: locale
            shortcuts: shortcut
            shortcut: intent categories
            intent: extra
            full-backup-content: include exclude
            data-extraction-rules: cloud-backup device-transfer
            cloud-backup: include exclude
            device-transfer: include exclude
            PreferenceScreen: PreferenceCategory Preference SwitchPreferenceCompat SwitchPreference CheckBoxPreference EditTextPreference ListPreference MultiSelectListPreference SeekBarPreference DropDownPreference
            PreferenceCategory: Preference SwitchPreferenceCompat SwitchPreference CheckBoxPreference EditTextPreference ListPreference MultiSelectListPreference SeekBarPreference DropDownPreference
        """)
    )
    fun children(k: XmlKind, parent: String?): List<String> = CHILDREN[k]?.get(parent ?: "^").orEmpty()
    fun kinds() = CHILDREN

    /** Grupos do catálogo de cada elemento. `item>selector` vale para um `item` dentro de um `selector`. */
    private val GROUPS: Map<XmlKind, Map<String, List<String>>> = mapOf(
        XmlKind.MANIFEST to table("""
            manifest: AndroidManifest
            application: AndroidManifestApplication
            activity: AndroidManifestActivity
            activity-alias: AndroidManifestActivityAlias
            service: AndroidManifestService
            receiver: AndroidManifestReceiver
            provider: AndroidManifestProvider
            provider>queries: AndroidManifestQueriesProvider
            package: AndroidManifestQueriesPackage
            intent-filter: AndroidManifestIntentFilter
            action: AndroidManifestAction
            category: AndroidManifestCategory
            data: AndroidManifestData
            meta-data: AndroidManifestMetaData
            uses-permission: AndroidManifestUsesPermission
            uses-permission-sdk-23: AndroidManifestUsesPermission
            uses-feature: AndroidManifestUsesFeature
            uses-sdk: AndroidManifestUsesSdk
            uses-library: AndroidManifestUsesLibrary
            uses-native-library: AndroidManifestUsesNativeLibrary
            uses-configuration: AndroidManifestUsesConfiguration
            supports-screens: AndroidManifestSupportsScreens
            permission: AndroidManifestPermission
            permission-group: AndroidManifestPermissionGroup
            permission-tree: AndroidManifestPermissionTree
            instrumentation: AndroidManifestInstrumentation
            grant-uri-permission: AndroidManifestGrantUriPermission
            path-permission: AndroidManifestPathPermission
            profileable: AndroidManifestProfileable
            property: AndroidManifestProperty
            layout: AndroidManifestLayout
            screen: AndroidManifestCompatibleScreensScreen
        """),
        XmlKind.DRAWABLE to table("""
            shape: GradientDrawable
            size: GradientDrawableSize
            gradient: GradientDrawableGradient
            solid: GradientDrawableSolid
            stroke: GradientDrawableStroke
            corners: DrawableCorners
            padding: GradientDrawablePadding
            selector: StateListDrawable
            layer-list: LayerDrawable
            ripple: RippleDrawable
            transition: LayerDrawable
            transition>animated-selector: AnimatedStateListDrawableTransition
            animated-selector: AnimatedStateListDrawable
            animation-list: AnimationDrawable
            level-list: LevelListDrawable
            item>selector: StateListDrawableItem DrawableStates
            item>animated-selector: AnimatedStateListDrawableItem DrawableStates
            item>layer-list: LayerDrawableItem
            item>ripple: LayerDrawableItem
            item>transition: LayerDrawableItem
            item>level-list: LevelListDrawableItem
            item>animation-list: AnimationDrawableItem
            inset: InsetDrawable
            clip: ClipDrawable
            scale: ScaleDrawable
            rotate: RotateDrawable
            animated-rotate: AnimatedRotateDrawable
            bitmap: BitmapDrawable
            nine-patch: NinePatchDrawable
            color: ColorDrawable
            vector: VectorDrawable
            group: VectorDrawableGroup
            path: VectorDrawablePath
            clip-path: VectorDrawableClipPath
            animated-vector: AnimatedVectorDrawable
            target: AnimatedVectorDrawableTarget
            background: AdaptiveIconDrawableLayer
            foreground: AdaptiveIconDrawableLayer
            monochrome: AdaptiveIconDrawableLayer
        """),
        XmlKind.MIPMAP to table("""
            bitmap: BitmapDrawable
            background: AdaptiveIconDrawableLayer
            foreground: AdaptiveIconDrawableLayer
            monochrome: AdaptiveIconDrawableLayer
        """),
        XmlKind.COLOR to table("""
            item: ColorStateListItem DrawableStates
            item>gradient: GradientColorItem
            gradient: GradientColor
        """),
        XmlKind.MENU to table("""
            menu: Menu
            group: MenuGroup
            item: MenuItem
        """),
        XmlKind.ANIM to table("""
            set: AnimationSet Animation
            alpha: AlphaAnimation Animation
            translate: TranslateAnimation Animation
            scale: ScaleAnimation Animation
            rotate: RotateAnimation Animation
            extend: ExtendAnimation Animation
            layoutAnimation: LayoutAnimation
            gridLayoutAnimation: GridLayoutAnimation LayoutAnimation
            accelerateInterpolator: AccelerateInterpolator
            decelerateInterpolator: DecelerateInterpolator
            anticipateInterpolator: AnticipateInterpolator
            overshootInterpolator: OvershootInterpolator
            anticipateOvershootInterpolator: AnticipateOvershootInterpolator
            cycleInterpolator: CycleInterpolator
            pathInterpolator: PathInterpolator
        """),
        XmlKind.ANIMATOR to table("""
            set: AnimatorSet
            objectAnimator: PropertyAnimator Animator
            animator: Animator
            item: StateListAnimatorItem DrawableStates
            propertyValuesHolder: PropertyValuesHolder
            keyframe: Keyframe
        """),
        XmlKind.FONT to table("""
            font-family: FontFamily
            font: FontFamilyFont
        """),
        XmlKind.NAVIGATION to table("""
            navigation: Navigator NavGraphNavigator
            fragment: Navigator FragmentNavigator
            dialog: Navigator DialogFragmentNavigator
            activity: Navigator ActivityNavigator
            include: NavInclude
            action: NavAction
            argument: NavArgument
            deepLink: NavDeepLink
        """),
        XmlKind.TRANSITION to table("""
            transitionSet: TransitionSet Transition
            autoTransition: Transition
            fade: Fade VisibilityTransition Transition
            slide: Slide VisibilityTransition Transition
            explode: VisibilityTransition Transition
            changeBounds: ChangeBounds Transition
            changeTransform: ChangeTransform Transition
            changeClipBounds: Transition
            changeImageTransform: Transition
            target: TransitionTarget
            transition: TransitionManager
        """),
        XmlKind.XML to table("""
            appwidget-provider: AppWidgetProviderInfo
            accessibility-service: AccessibilityService
            searchable: Searchable
            locale: LocaleConfig_Locale
            shortcut: Shortcut
            categories: ShortcutCategories
            intent: Intent
            extra: Extra
            PreferenceScreen: Preference PreferenceScreen
            PreferenceCategory: Preference PreferenceGroup
            Preference: Preference
            SwitchPreferenceCompat: Preference SwitchPreferenceCompat
            SwitchPreference: Preference SwitchPreference
            CheckBoxPreference: Preference CheckBoxPreference
            EditTextPreference: Preference DialogPreference EditTextPreference
            ListPreference: Preference DialogPreference ListPreference
            MultiSelectListPreference: Preference DialogPreference MultiSelectListPreference
            SeekBarPreference: Preference SeekBarPreference
            DropDownPreference: Preference DialogPreference ListPreference
        """)
    )
    fun groups(k: XmlKind, tag: String, parent: String?): List<String> = GROUPS[k]?.let { it["$tag>$parent"] ?: it[tag] }.orEmpty()
    fun allGroups() = GROUPS.values.flatMap { it.values.flatten() }.toSet()

    /** Atributos sem prefixo e os valores de cada um, separados por `|`. */
    private val PLAIN: Map<String, List<String>> = mapOf(
        "MANIFEST:manifest" to w("package"),
        "VALUES:string" to w("name translatable=true|false formatted=true|false"), "VALUES:style" to w("name parent"), "VALUES:item" to w("name type=id|string|color|dimen|drawable|bool|integer|layout|fraction format"),
        "VALUES:item>plurals" to w("quantity=zero|one|two|few|many|other"), "VALUES:attr" to w("name format=string|color|dimension|boolean|integer|float|reference|enum|flags|fraction"), "VALUES:enum" to w("name value"), "VALUES:flag" to w("name value"),
        "VALUES:string-array" to w("name translatable=true|false"), "VALUES:plurals" to w("name"), "VALUES:xliff:g" to w("id example"),
        "DRAWABLE:aapt:attr" to w("name=android:fillColor|android:strokeColor|android:drawable|android:animation"),
        "LAYOUT:include" to w("layout"), "LAYOUT:view" to w("class"), "LAYOUT:variable" to w("name type"), "LAYOUT:import" to w("type alias"), "LAYOUT:data" to w("class"),
        "XML:base-config" to w("cleartextTrafficPermitted=true|false"), "XML:domain-config" to w("cleartextTrafficPermitted=true|false"), "XML:domain" to w("includeSubdomains=true|false"),
        "XML:certificates" to w("src=system|user overridePins=true|false"), "XML:pin-set" to w("expiration"), "XML:pin" to w("digest=SHA-256"),
        "XML:include" to w("domain=file|database|sharedpref|external|root path requireFlags=clientSideEncryption|deviceToDeviceTransfer"), "XML:exclude" to w("domain=file|database|sharedpref|external|root path"),
        "XML:cloud-backup" to w("disableIfNoEncryptionCapabilities=true|false")
    ) + w("files-path cache-path external-path external-files-path external-cache-path external-media-path root-path").associate { "XML:$it" to w("name path") }
    fun plain(k: XmlKind, tag: String, parent: String?): Map<String, List<String>> = (PLAIN["$k:$tag>$parent"] ?: PLAIN["$k:$tag"] ?: if (k == XmlKind.VALUES && tag != "resources" && parent == "resources") listOf("name") else emptyList())
        .associate { it.substringBefore('=') to it.substringAfter('=', "").split('|').filter { v -> v.isNotEmpty() } }

    /** Atributos que o Android Studio escreve logo com a tag. */
    fun required(k: XmlKind, tag: String, parent: String?): List<String> = when (k) {
        XmlKind.LAYOUT -> when (tag) { "include" -> listOf("layout"); "merge", "requestFocus", "data", "layout", "tag" -> emptyList(); "variable" -> listOf("name", "type"); "import" -> listOf("type"); "fragment" -> listOf("android:name", "android:layout_width", "android:layout_height"); else -> listOf("android:layout_width", "android:layout_height") }
        XmlKind.VALUES -> when { tag == "resources" || tag == "eat-comment" || ':' in tag || tag.length == 1 -> emptyList(); tag == "item" && parent == "plurals" -> listOf("quantity"); tag == "item" && parent != "style" && parent != "resources" -> emptyList(); else -> listOf("name") }
        XmlKind.MANIFEST -> when (tag) {
            "activity", "service", "receiver", "action", "category", "uses-permission", "uses-permission-sdk-23", "uses-feature", "uses-library", "uses-native-library", "permission", "package", "property" -> listOf("android:name")
            "provider" -> if (parent == "queries") listOf("android:authorities") else listOf("android:name", "android:authorities")
            "activity-alias" -> listOf("android:name", "android:targetActivity"); "meta-data" -> listOf("android:name", "android:value"); else -> emptyList()
        }
        XmlKind.DRAWABLE, XmlKind.MIPMAP -> when (tag) {
            "vector" -> listOf("android:width", "android:height", "android:viewportWidth", "android:viewportHeight"); "path", "clip-path" -> listOf("android:pathData"); "solid", "color", "ripple" -> listOf("android:color")
            "background", "foreground", "monochrome" -> listOf("android:drawable"); "bitmap", "nine-patch" -> listOf("android:src"); "target" -> listOf("android:name", "android:animation"); "corners" -> listOf("android:radius")
            "stroke" -> listOf("android:width", "android:color"); "aapt:attr" -> listOf("name"); else -> emptyList()
        }
        XmlKind.COLOR -> if (tag == "item") listOf("android:color") else emptyList()
        XmlKind.MENU -> if (tag == "item") listOf("android:id", "android:title") else emptyList()
        XmlKind.NAVIGATION -> when (tag) { "fragment", "dialog", "activity" -> listOf("android:id", "android:name"); "action" -> listOf("android:id", "app:destination"); "argument" -> listOf("android:name"); "include" -> listOf("app:graph"); "navigation" -> listOf("android:id", "app:startDestination"); else -> emptyList() }
        XmlKind.FONT -> if (tag == "font") listOf("android:font") else emptyList()
        else -> emptyList()
    }

    /** As vistas mais usadas aparecem primeiro. */
    val COMMON_VIEWS = w("TextView Button ImageView EditText LinearLayout androidx.constraintlayout.widget.ConstraintLayout FrameLayout ScrollView androidx.recyclerview.widget.RecyclerView ImageButton CheckBox Switch RadioButton RadioGroup ProgressBar SeekBar Spinner View Space RelativeLayout androidx.cardview.widget.CardView com.google.android.material.button.MaterialButton com.google.android.material.textfield.TextInputLayout com.google.android.material.textfield.TextInputEditText include merge fragment ListView GridLayout WebView HorizontalScrollView")
    val COMMON_ATTRS = w("id layout_width layout_height name text layout_constraintTop_toTopOf layout_constraintStart_toStartOf layout_constraintEnd_toEndOf layout_constraintBottom_toBottomOf src orientation gravity layout_gravity layout_weight layout_margin padding background textSize textColor textStyle hint inputType onClick visibility contentDescription layout_marginTop layout_marginBottom layout_marginStart layout_marginEnd paddingStart paddingEnd paddingTop paddingBottom theme style label icon exported title color drawable fontFamily maxLines ellipsize enabled")
    /** Nunca fazem sentido numa app atual ou são trocados por outros: ficam no fim. */
    val OLD_ATTRS = w("layout_marginLeft layout_marginRight paddingLeft paddingRight drawableLeft drawableRight singleLine layout_alignParentLeft layout_alignParentRight").toSet()

    val TOOLS = linkedMapOf<String, List<String>>(
        "context" to emptyList(), "ignore" to w("HardcodedText ContentDescription UnusedAttribute MissingConstraints RtlHardcoded SmallSp SpUsage Autofill TextFields NestedWeights UselessParent Overdraw MissingTranslation UnusedResources TypographyEllipsis ScrollViewSize LabelFor ExtraText"),
        "targetApi" to emptyList(), "listitem" to emptyList(), "itemCount" to emptyList(), "listheader" to emptyList(), "listfooter" to emptyList(), "layout" to emptyList(), "showIn" to emptyList(), "menu" to emptyList(),
        "openDrawer" to w("start end left right"), "parentTag" to emptyList(), "viewBindingIgnore" to w("true false"), "viewBindingType" to emptyList(), "composableName" to emptyList(), "locale" to emptyList(), "shrinkMode" to w("strict safe"), "keep" to emptyList(), "discard" to emptyList()
    )
    val TOOLS_MANIFEST = linkedMapOf("node" to w("merge replace remove removeAll strict merge-only-attributes"), "replace" to emptyList(), "remove" to emptyList(), "strict" to emptyList(), "overrideLibrary" to emptyList(), "selector" to emptyList(), "targetApi" to emptyList(), "ignore" to w("AllowBackup MissingApplicationIcon GoogleAppIndexingWarning ExportedActivity ProtectedPermissions ScopedStorage QueryAllPackagesPermission LockedOrientationActivity"))
    val SAMPLES = w("@tools:sample/lorem @tools:sample/lorem/random @tools:sample/full_names @tools:sample/first_names @tools:sample/last_names @tools:sample/cities @tools:sample/us_phones @tools:sample/us_zipcodes @tools:sample/date/ddmmyy @tools:sample/date/hhmm @tools:sample/avatars @tools:sample/backgrounds/scenic")

    val FONTS = w("sans-serif sans-serif-light sans-serif-thin sans-serif-medium sans-serif-black sans-serif-condensed sans-serif-condensed-light sans-serif-condensed-medium serif monospace serif-monospace casual cursive sans-serif-smallcaps")
    val UNITS = w("dp sp px pt in mm")

    /** Tipo de recurso que um atributo do formato `reference` espera, pelo fim do nome. O primeiro que servir ganha. */
    private val REFERENCES: List<Pair<Regex, List<String>>> = listOf(
        "^(id|checkedButton|checkedChip|startDestination|destination|popUpTo|popUpToInclusive)$|^layout_(below|above|align(?!Parent|Mode)|toLeft|toRight|toStart|toEnd|anchor$|constraint(Top|Bottom|Start|End|Left|Right|Baseline|Circle)($|_to))|^(labelFor|nextFocus|accessibilityTraversal|nextCluster|hideOnEventAncestor|handle|content$|toolbarId|liftOnScrollTargetViewId|barrierAllows|constraint_referenced)" to "id",
        "(^|[a-z])(Layout|layout)$|^(layout|listitem|listheader|listfooter|showIn|actionLayout|headerLayout|dropDownItemLayout|initialLayout|previewLayout|initialKeyguardLayout|keyboardLayout)" to "layout",
        "^(menu|itemMenu)$|Menu$" to "menu", "^(style|theme|popupTheme)$|Style$|TextAppearance|textAppearance|Theme$|themeOverlay|ThemeOverlay|shapeAppearance" to "style",
        "(?i)^fontFamily$|^font$|FontFamily$" to "font", "^(navGraph|graph)$" to "navigation", "(?i)animator$" to "animator", "(?i)interpolator" to "interpolator anim", "(?i)transition(?!Name)" to "transition",
        "(?i)animation" to "anim", "^(entries|entryValues)$|Entries$|Values$" to "array", "^(networkSecurityConfig|dataExtractionRules|fullBackupContent|localeConfig|configure|resource)$" to "xml",
        "^(icon|roundIcon|logo|banner)$" to "mipmap drawable", "(?i)(src|srcCompat|drawable|icon|image|background|foreground|divider|thumb|track|button|indicator|selector|scrim|navigationIcon|logo|cursor)" to "drawable color mipmap",
        "(?i)(color|tint)" to "color", "(?i)(text|title|hint|label|description|message|summary)" to "string"
    ).map { (r, t) -> Regex(r) to w(t) }
    fun references(attr: String): List<String>? = REFERENCES.firstOrNull { it.first.containsMatchIn(attr) }?.second

    val MANIFEST_SUPER = mapOf("activity" to "Activity", "service" to "Service", "receiver" to "BroadcastReceiver", "provider" to "ContentProvider", "application" to "Application")
    val LIBRARY_CLASSES = mapOf(
        "layoutManager" to w("androidx.recyclerview.widget.LinearLayoutManager androidx.recyclerview.widget.GridLayoutManager androidx.recyclerview.widget.StaggeredGridLayoutManager"),
        "layout_behavior" to w("@string/appbar_scrolling_view_behavior @string/bottom_sheet_behavior @string/hide_bottom_view_on_scroll_behavior")
    )
}
