package pt.forja.core

/** Conhecimento sobre a API do Compose: parâmetros, imports e sugestões. */
object Library {
    private fun p(s: String) = s.split(' ').filter { it.isNotEmpty() }
    private const val M3 = "androidx.compose.material3."
    private const val F = "androidx.compose.foundation."
    private const val L = "androidx.compose.foundation.layout."
    private const val UI = "androidx.compose.ui."
    private const val RT = "androidx.compose.runtime."

    /** Nome -> parâmetros pela ordem da assinatura real. */
    val COMPOSABLES: Map<String, List<String>> = mapOf(
        "Text" to p("text modifier color fontSize fontStyle fontWeight fontFamily letterSpacing textDecoration textAlign lineHeight overflow softWrap maxLines minLines onTextLayout style"),
        "BasicText" to p("text modifier style"),
        "Column" to p("modifier verticalArrangement horizontalAlignment content"),
        "Row" to p("modifier horizontalArrangement verticalAlignment content"),
        "Box" to p("modifier contentAlignment propagateMinConstraints content"),
        "FlowRow" to p("modifier horizontalArrangement verticalArrangement maxItemsInEachRow maxLines overflow content"),
        "FlowColumn" to p("modifier verticalArrangement horizontalArrangement maxItemsInEachColumn maxLines overflow content"),
        "Spacer" to p("modifier"),
        "LazyColumn" to p("modifier state contentPadding reverseLayout verticalArrangement horizontalAlignment flingBehavior userScrollEnabled content"),
        "LazyRow" to p("modifier state contentPadding reverseLayout horizontalArrangement verticalAlignment flingBehavior userScrollEnabled content"),
        "LazyVerticalGrid" to p("columns modifier state contentPadding reverseLayout verticalArrangement horizontalArrangement flingBehavior userScrollEnabled content"),
        "LazyHorizontalGrid" to p("rows modifier state contentPadding reverseLayout horizontalArrangement verticalArrangement flingBehavior userScrollEnabled content"),
        "HorizontalPager" to p("state modifier contentPadding pageSize content"),
        "VerticalPager" to p("state modifier contentPadding pageSize content"),
        "Button" to p("onClick modifier enabled shape colors elevation border contentPadding interactionSource content"),
        "ElevatedButton" to p("onClick modifier enabled shape colors elevation border contentPadding interactionSource content"),
        "FilledTonalButton" to p("onClick modifier enabled shape colors elevation border contentPadding interactionSource content"),
        "OutlinedButton" to p("onClick modifier enabled shape colors elevation border contentPadding interactionSource content"),
        "TextButton" to p("onClick modifier enabled shape colors elevation border contentPadding interactionSource content"),
        "IconButton" to p("onClick modifier enabled colors interactionSource content"),
        "FilledIconButton" to p("onClick modifier enabled shape colors interactionSource content"),
        "FilledTonalIconButton" to p("onClick modifier enabled shape colors interactionSource content"),
        "OutlinedIconButton" to p("onClick modifier enabled shape colors border interactionSource content"),
        "FloatingActionButton" to p("onClick modifier shape containerColor contentColor elevation interactionSource content"),
        "SmallFloatingActionButton" to p("onClick modifier shape containerColor contentColor elevation interactionSource content"),
        "LargeFloatingActionButton" to p("onClick modifier shape containerColor contentColor elevation interactionSource content"),
        "ExtendedFloatingActionButton" to p("onClick modifier shape containerColor contentColor elevation interactionSource content"),
        "Icon" to p("imageVector contentDescription modifier tint"),
        "Image" to p("painter contentDescription modifier alignment contentScale alpha colorFilter"),
        "AsyncImage" to p("model contentDescription modifier"),
        "Card" to p("modifier shape colors elevation border content"),
        "ElevatedCard" to p("modifier shape colors elevation content"),
        "OutlinedCard" to p("modifier shape colors elevation border content"),
        "Surface" to p("modifier shape color contentColor tonalElevation shadowElevation border content"),
        "Scaffold" to p("modifier topBar bottomBar snackbarHost floatingActionButton floatingActionButtonPosition containerColor contentColor contentWindowInsets content"),
        "TopAppBar" to p("title modifier navigationIcon actions expandedHeight windowInsets colors scrollBehavior"),
        "CenterAlignedTopAppBar" to p("title modifier navigationIcon actions expandedHeight windowInsets colors scrollBehavior"),
        "MediumTopAppBar" to p("title modifier navigationIcon actions collapsedHeight expandedHeight windowInsets colors scrollBehavior"),
        "LargeTopAppBar" to p("title modifier navigationIcon actions collapsedHeight expandedHeight windowInsets colors scrollBehavior"),
        "BottomAppBar" to p("modifier containerColor contentColor tonalElevation contentPadding windowInsets content"),
        "NavigationBar" to p("modifier containerColor contentColor tonalElevation windowInsets content"),
        "NavigationBarItem" to p("selected onClick icon modifier enabled label alwaysShowLabel colors interactionSource"),
        "NavigationRail" to p("modifier containerColor contentColor header windowInsets content"),
        "NavigationRailItem" to p("selected onClick icon modifier enabled label alwaysShowLabel colors interactionSource"),
        "TextField" to p("value onValueChange modifier enabled readOnly textStyle label placeholder leadingIcon trailingIcon prefix suffix supportingText isError visualTransformation keyboardOptions keyboardActions singleLine maxLines minLines interactionSource shape colors"),
        "OutlinedTextField" to p("value onValueChange modifier enabled readOnly textStyle label placeholder leadingIcon trailingIcon prefix suffix supportingText isError visualTransformation keyboardOptions keyboardActions singleLine maxLines minLines interactionSource shape colors"),
        "BasicTextField" to p("value onValueChange modifier enabled readOnly textStyle keyboardOptions keyboardActions singleLine maxLines minLines"),
        "Checkbox" to p("checked onCheckedChange modifier enabled colors interactionSource"),
        "Switch" to p("checked onCheckedChange modifier thumbContent enabled colors interactionSource"),
        "RadioButton" to p("selected onClick modifier enabled colors interactionSource"),
        "Slider" to p("value onValueChange modifier enabled valueRange steps onValueChangeFinished colors interactionSource"),
        "CircularProgressIndicator" to p("progress modifier color strokeWidth trackColor strokeCap"),
        "LinearProgressIndicator" to p("progress modifier color trackColor strokeCap"),
        "HorizontalDivider" to p("modifier thickness color"),
        "VerticalDivider" to p("modifier thickness color"),
        "Divider" to p("modifier thickness color"),
        "ListItem" to p("headlineContent modifier overlineContent supportingContent leadingContent trailingContent colors tonalElevation shadowElevation"),
        "AssistChip" to p("onClick label modifier enabled leadingIcon trailingIcon shape colors elevation border interactionSource"),
        "SuggestionChip" to p("onClick label modifier enabled icon shape colors elevation border interactionSource"),
        "FilterChip" to p("selected onClick label modifier enabled leadingIcon trailingIcon shape colors elevation border interactionSource"),
        "InputChip" to p("selected onClick label modifier enabled leadingIcon avatar trailingIcon shape colors elevation border interactionSource"),
        "Badge" to p("modifier containerColor contentColor content"),
        "BadgedBox" to p("badge modifier content"),
        "TabRow" to p("selectedTabIndex modifier containerColor contentColor indicator divider tabs"),
        "PrimaryTabRow" to p("selectedTabIndex modifier containerColor contentColor indicator divider tabs"),
        "SecondaryTabRow" to p("selectedTabIndex modifier containerColor contentColor indicator divider tabs"),
        "ScrollableTabRow" to p("selectedTabIndex modifier containerColor contentColor edgePadding indicator divider tabs"),
        "Tab" to p("selected onClick modifier enabled text icon selectedContentColor unselectedContentColor interactionSource"),
        "AlertDialog" to p("onDismissRequest confirmButton modifier dismissButton icon title text shape"),
        "Dialog" to p("onDismissRequest properties content"),
        "ModalBottomSheet" to p("onDismissRequest modifier sheetState sheetMaxWidth shape containerColor contentColor tonalElevation scrimColor dragHandle content"),
        "DropdownMenu" to p("expanded onDismissRequest modifier offset content"),
        "DropdownMenuItem" to p("text onClick modifier leadingIcon trailingIcon enabled colors contentPadding"),
        "SnackbarHost" to p("hostState modifier snackbar"),
        "Snackbar" to p("modifier action dismissAction actionOnNewLine shape containerColor contentColor content"),
        "Canvas" to p("modifier onDraw"),
        "MaterialTheme" to p("colorScheme shapes typography content"),
        "AnimatedVisibility" to p("visible modifier enter exit label content"),
        "AnimatedContent" to p("targetState modifier transitionSpec contentAlignment label contentKey content"),
        "Crossfade" to p("targetState modifier animationSpec label content"),
        "SelectionContainer" to p("modifier content"),
        "NavHost" to p("navController startDestination modifier contentAlignment route")
    )

    /** Construtores de valores: nome -> parâmetros, usados também para ler campos. */
    val VALUES: Map<String, List<String>> = mapOf(
        "RoundedCornerShape" to emptyList(), "CutCornerShape" to emptyList(), "PaddingValues" to emptyList(),
        "TextStyle" to p("color fontSize fontWeight fontStyle"), "BorderStroke" to p("width brush"),
        "Size" to p("width height"), "Offset" to p("x y"), "DpSize" to p("width height"), "CornerRadius" to p("x y"),
        "Stroke" to p("width miter cap join pathEffect"), "KeyboardOptions" to p("capitalization autoCorrectEnabled keyboardType imeAction"),
        "KeyboardActions" to emptyList(), "Typography" to emptyList(), "Shapes" to p("extraSmall small medium large extraLarge"),
        "PasswordVisualTransformation" to emptyList(), "DialogProperties" to emptyList(), "FontFamily" to emptyList(), "Font" to emptyList(),
        "SpanStyle" to emptyList(), "GridItemSpan" to p("currentLineSpan"), "MutableInteractionSource" to emptyList(),
        "lightColorScheme" to emptyList(), "darkColorScheme" to emptyList(), "painterResource" to p("id"),
        "tween" to p("durationMillis"), "spring" to emptyList(), "fadeIn" to emptyList(), "fadeOut" to emptyList(),
        "slideInVertically" to emptyList(), "slideOutVertically" to emptyList(), "slideInHorizontally" to emptyList(),
        "slideOutHorizontally" to emptyList(), "expandVertically" to emptyList(), "shrinkVertically" to emptyList(),
        "scaleIn" to emptyList(), "scaleOut" to emptyList(), "infiniteRepeatable" to emptyList(), "keyframes" to emptyList(),
        "rememberScrollState" to emptyList(), "rememberLazyListState" to emptyList(), "rememberLazyGridState" to emptyList(),
        "rememberModalBottomSheetState" to emptyList(), "rememberTopAppBarState" to emptyList(), "Intent" to emptyList(),
        "dynamicLightColorScheme" to emptyList(), "dynamicDarkColorScheme" to emptyList(), "rememberInfiniteTransition" to emptyList(),
        "FocusRequester" to emptyList()
    )

    private val PKG = HashMap<String, String>().apply {
        fun add(pkg: String, names: String) = p(names).forEach { put(it, pkg + it) }
        add(M3, "Text Button ElevatedButton FilledTonalButton OutlinedButton TextButton IconButton FilledIconButton FilledTonalIconButton OutlinedIconButton FloatingActionButton SmallFloatingActionButton LargeFloatingActionButton ExtendedFloatingActionButton Icon Card ElevatedCard OutlinedCard Surface Scaffold TopAppBar CenterAlignedTopAppBar MediumTopAppBar LargeTopAppBar BottomAppBar NavigationBar NavigationBarItem NavigationRail NavigationRailItem TextField OutlinedTextField Checkbox Switch RadioButton Slider CircularProgressIndicator LinearProgressIndicator HorizontalDivider VerticalDivider ListItem AssistChip SuggestionChip FilterChip InputChip Badge BadgedBox TabRow PrimaryTabRow SecondaryTabRow ScrollableTabRow Tab AlertDialog ModalBottomSheet DropdownMenu DropdownMenuItem SnackbarHost SnackbarHostState Snackbar MaterialTheme Typography Shapes ButtonDefaults CardDefaults TopAppBarDefaults TextFieldDefaults OutlinedTextFieldDefaults FloatingActionButtonDefaults NavigationBarItemDefaults IconButtonDefaults ExperimentalMaterial3Api lightColorScheme darkColorScheme dynamicLightColorScheme dynamicDarkColorScheme rememberModalBottomSheetState LocalContentColor LocalTextStyle")
        add(L, "Column Row Box Spacer FlowRow FlowColumn Arrangement PaddingValues ExperimentalLayoutApi padding fillMaxSize fillMaxWidth fillMaxHeight size width height widthIn heightIn sizeIn wrapContentSize wrapContentHeight wrapContentWidth aspectRatio offset systemBarsPadding statusBarsPadding navigationBarsPadding imePadding safeDrawingPadding defaultMinSize")
        add(F, "Canvas Image BorderStroke background border clickable combinedClickable horizontalScroll verticalScroll rememberScrollState isSystemInDarkTheme ExperimentalFoundationApi")
        add(F + "lazy.", "LazyColumn LazyRow items itemsIndexed rememberLazyListState")
        add(F + "lazy.grid.", "LazyVerticalGrid LazyHorizontalGrid GridCells GridItemSpan rememberLazyGridState")
        add(F + "pager.", "HorizontalPager VerticalPager rememberPagerState")
        add(F + "shape.", "RoundedCornerShape CircleShape CutCornerShape")
        add(F + "text.", "KeyboardOptions KeyboardActions BasicTextField BasicText")
        add(F + "text.selection.", "SelectionContainer")
        add(RT, "Composable remember mutableStateOf mutableIntStateOf mutableFloatStateOf mutableLongStateOf mutableDoubleStateOf mutableStateListOf mutableStateMapOf derivedStateOf getValue setValue LaunchedEffect DisposableEffect SideEffect rememberCoroutineScope CompositionLocalProvider compositionLocalOf staticCompositionLocalOf collectAsState key rememberUpdatedState")
        add(RT + "saveable.", "rememberSaveable")
        add(UI, "Modifier Alignment")
        add(UI + "draw.", "clip alpha shadow rotate scale drawBehind blur")
        add(UI + "graphics.", "Color Brush RectangleShape ColorFilter graphicsLayer Path")
        add(UI + "graphics.drawscope.", "Stroke Fill")
        add(UI + "graphics.vector.", "ImageVector")
        add(UI + "geometry.", "Offset Size CornerRadius")
        add(UI + "layout.", "ContentScale")
        add(UI + "platform.", "LocalContext LocalConfiguration LocalDensity LocalFocusManager testTag")
        add(UI + "res.", "stringResource painterResource colorResource dimensionResource")
        add(UI + "semantics.", "semantics contentDescription")
        add(UI + "text.", "TextStyle AnnotatedString buildAnnotatedString SpanStyle withStyle")
        add(UI + "text.font.", "FontWeight FontFamily FontStyle Font")
        add(UI + "text.input.", "KeyboardType ImeAction PasswordVisualTransformation VisualTransformation KeyboardCapitalization")
        add(UI + "text.style.", "TextAlign TextOverflow TextDecoration")
        add(UI + "tooling.preview.", "Preview PreviewParameter")
        add(UI + "unit.", "dp sp em Dp TextUnit DpSize IntOffset")
        add(UI + "window.", "Dialog DialogProperties")
        add("androidx.compose.animation.", "AnimatedVisibility AnimatedContent Crossfade animateContentSize animateColorAsState fadeIn fadeOut slideInVertically slideOutVertically slideInHorizontally slideOutHorizontally expandVertically shrinkVertically scaleIn scaleOut")
        add("androidx.compose.animation.core.", "animateFloatAsState animateDpAsState animateIntAsState tween spring infiniteRepeatable rememberInfiniteTransition animateFloat RepeatMode LinearEasing FastOutSlowInEasing")
        add("androidx.compose.material.icons.", "Icons")
        add("androidx.lifecycle.", "ViewModel viewModelScope")
        add("androidx.lifecycle.viewmodel.compose.", "viewModel")
        add("androidx.lifecycle.compose.", "collectAsStateWithLifecycle")
        add("androidx.navigation.compose.", "NavHost composable rememberNavController currentBackStackEntryAsState")
        add("androidx.navigation.", "NavController NavHostController")
        add("androidx.activity.compose.", "setContent BackHandler rememberLauncherForActivityResult")
        add("androidx.activity.", "ComponentActivity enableEdgeToEdge")
        add("android.os.", "Bundle Build")
        add("android.content.", "Context Intent")
        add("android.widget.", "Toast")
        add("android.util.", "Log")
        add("kotlinx.coroutines.", "launch delay Dispatchers withContext CoroutineScope Job async")
        add("kotlinx.coroutines.flow.", "MutableStateFlow StateFlow asStateFlow Flow SharedFlow MutableSharedFlow update collectLatest")
    }
    val ICONS = p("Add Clear Search Home Menu Settings Favorite FavoriteBorder Person Star Edit Delete Check CheckCircle Close Info Warning Email Phone Lock Share ShoppingCart Refresh PlayArrow Place Notifications MoreVert List KeyboardArrowUp KeyboardArrowDown KeyboardArrowLeft KeyboardArrowRight Face DateRange Create Call Build ArrowBack ArrowForward ArrowDropDown AccountCircle AccountBox AddCircle ThumbUp Send ExitToApp Done")
    val AUTO_MIRRORED = setOf("ArrowBack", "ArrowForward", "List", "Send", "ExitToApp", "KeyboardArrowLeft", "KeyboardArrowRight")

    fun importOf(name: String): String? = PKG[name]
    val importable: Set<String> get() = PKG.keys

    val MODIFIERS = listOf(
        "padding(|.dp)", "fillMaxSize()|", "fillMaxWidth()|", "fillMaxHeight()|", "size(|.dp)", "width(|.dp)", "height(|.dp)",
        "background(|)", "clip(|)", "border(1.dp, |)", "clickable { | }", "weight(1f)|", "align(Alignment.|)", "offset(|)",
        "verticalScroll(rememberScrollState())|", "horizontalScroll(rememberScrollState())|", "alpha(|f)", "rotate(|f)", "scale(|f)",
        "shadow(|.dp)", "aspectRatio(|f)", "widthIn(|)", "heightIn(|)", "wrapContentSize()|", "wrapContentHeight()|",
        "animateContentSize()|", "systemBarsPadding()|", "statusBarsPadding()|", "navigationBarsPadding()|", "imePadding()|",
        "graphicsLayer { | }", "testTag(\"|\")", "then(|)", "semantics { | }", "defaultMinSize(|)", "drawBehind { | }"
    )

    /** Membros sugeridos depois de `Nome.` */
    val MEMBERS: Map<String, List<String>> = mapOf(
        "Alignment" to p("TopStart TopCenter TopEnd CenterStart Center CenterEnd BottomStart BottomCenter BottomEnd Top CenterVertically Bottom Start CenterHorizontally End"),
        "Arrangement" to listOf("spacedBy(|.dp)", "Top", "Bottom", "Center", "Start", "End", "SpaceBetween", "SpaceAround", "SpaceEvenly"),
        "Color" to ColorV.NAMED.keys.toList(),
        "FontWeight" to p("Thin ExtraLight Light Normal Medium SemiBold Bold ExtraBold Black"),
        "FontStyle" to p("Normal Italic"), "FontFamily" to p("Default SansSerif Serif Monospace Cursive"),
        "TextAlign" to p("Start Center End Left Right Justify"), "TextOverflow" to p("Ellipsis Clip Visible"),
        "TextDecoration" to p("None Underline LineThrough"), "ContentScale" to p("Crop Fit FillBounds FillWidth FillHeight Inside None"),
        "KeyboardType" to p("Text Number Phone Email Password Uri Decimal"), "ImeAction" to p("Done Go Next Search Send Default"),
        "GridCells" to listOf("Fixed(|)", "Adaptive(|.dp)"), "Icons" to p("Default Filled Outlined Rounded Sharp TwoTone AutoMirrored"),
        "MaterialTheme" to p("colorScheme typography shapes"),
        "colorScheme" to p("primary onPrimary primaryContainer onPrimaryContainer secondary onSecondary secondaryContainer onSecondaryContainer tertiary onTertiary tertiaryContainer onTertiaryContainer background onBackground surface onSurface surfaceVariant onSurfaceVariant surfaceContainer surfaceContainerLow surfaceContainerHigh error onError errorContainer onErrorContainer outline outlineVariant"),
        "typography" to p("displayLarge displayMedium displaySmall headlineLarge headlineMedium headlineSmall titleLarge titleMedium titleSmall bodyLarge bodyMedium bodySmall labelLarge labelMedium labelSmall"),
        "shapes" to p("extraSmall small medium large extraLarge"),
        "Brush" to listOf("verticalGradient(listOf(|))", "horizontalGradient(listOf(|))", "linearGradient(listOf(|))", "radialGradient(listOf(|))"),
        "ButtonDefaults" to listOf("buttonColors(containerColor = |)", "outlinedButtonColors(|)", "textButtonColors(|)", "shape"),
        "CardDefaults" to listOf("cardColors(containerColor = |)", "cardElevation(defaultElevation = |.dp)"),
        "TopAppBarDefaults" to listOf("topAppBarColors(containerColor = |)", "pinnedScrollBehavior()", "enterAlwaysScrollBehavior()")
    )

    val SNIPPETS: Map<String, String> = mapOf(
        "Text" to "Text(\"|\")", "Button" to "Button(onClick = { | }) {\n    Text(\"\")\n}", "Column" to "Column {\n    |\n}",
        "Row" to "Row {\n    |\n}", "Box" to "Box {\n    |\n}", "Card" to "Card {\n    |\n}", "Surface" to "Surface {\n    |\n}",
        "Spacer" to "Spacer(Modifier.height(|.dp))", "LazyColumn" to "LazyColumn {\n    items(|) { item ->\n    }\n}",
        "LazyRow" to "LazyRow {\n    items(|) { item ->\n    }\n}", "Icon" to "Icon(Icons.Default.|, contentDescription = null)",
        "IconButton" to "IconButton(onClick = { | }) {\n}", "Scaffold" to "Scaffold { padding ->\n    |\n}",
        "TextField" to "TextField(value = |, onValueChange = { })", "OutlinedTextField" to "OutlinedTextField(value = |, onValueChange = { })",
        "Switch" to "Switch(checked = |, onCheckedChange = { })", "Checkbox" to "Checkbox(checked = |, onCheckedChange = { })",
        "Slider" to "Slider(value = |, onValueChange = { })", "remember" to "remember { | }",
        "mutableStateOf" to "mutableStateOf(|)", "LaunchedEffect" to "LaunchedEffect(Unit) {\n    |\n}",
        "TopAppBar" to "TopAppBar(title = { Text(\"|\") })", "AlertDialog" to "AlertDialog(\n    onDismissRequest = { | },\n    confirmButton = { }\n)"
    )

    /** Modelos ao vivo, como no Android Studio. */
    val LIVE: Map<String, Pair<String, String>> = mapOf(
        "comp" to ("função @Composable" to "@Composable\nfun |(modifier: Modifier = Modifier) {\n}"),
        "prev" to ("função @Preview" to "@Preview(showBackground = true)\n@Composable\nprivate fun |Preview() {\n}"),
        "state" to ("estado com remember" to "var | by remember { mutableStateOf() }"),
        "fun" to ("função" to "fun |() {\n}"),
        "dclass" to ("data class" to "data class |(val id: Int)"),
        "vm" to ("ViewModel" to "class |ViewModel : ViewModel() {\n}"),
        "fori" to ("ciclo for" to "for (i in 0 until |) {\n}"),
        "logd" to ("Log.d" to "Log.d(\"|\", \"\")")
    )
}
