package pt.forja.core

/** O que fazem os atributos mais usados, em português. Os outros têm a descrição do Android, em inglês, que vem no [XmlCatalog.docs]. */
internal object XmlDocs {
    private val PT: Map<String, String> = """
        id|O nome da vista, para a encontrar no código e para outras se alinharem com ela. Cria-se com @+id/nome.
        layout_width|A largura da vista. match_parent ocupa a do pai, wrap_content só a do conteúdo, e também pode ser uma medida em dp.
        layout_height|A altura da vista. match_parent ocupa a do pai, wrap_content só a do conteúdo, e também pode ser uma medida em dp.
        layout_margin|Espaço por fora da vista, dos quatro lados.
        layout_marginTop|Espaço por fora, em cima.
        layout_marginBottom|Espaço por fora, em baixo.
        layout_marginStart|Espaço por fora, do lado onde começa a leitura.
        layout_marginEnd|Espaço por fora, do lado onde acaba a leitura.
        layout_marginHorizontal|Espaço por fora, à esquerda e à direita.
        layout_marginVertical|Espaço por fora, em cima e em baixo.
        layout_weight|Num LinearLayout, a parte do espaço livre que cabe a esta vista. Usa-se com 0dp na direção em que ela cresce.
        layout_gravity|Onde fica a vista dentro do pai. Para o conteúdo da própria vista, usa gravity.
        gravity|Onde fica o conteúdo dentro da vista. Para mover a própria vista no pai, usa layout_gravity.
        orientation|A direção em que os filhos são postos: uns ao lado dos outros (horizontal) ou uns por baixo dos outros (vertical).
        padding|Espaço por dentro da vista, entre o limite e o conteúdo, dos quatro lados.
        paddingTop|Espaço por dentro, em cima.
        paddingBottom|Espaço por dentro, em baixo.
        paddingStart|Espaço por dentro, do lado onde começa a leitura.
        paddingEnd|Espaço por dentro, do lado onde acaba a leitura.
        paddingHorizontal|Espaço por dentro, à esquerda e à direita.
        paddingVertical|Espaço por dentro, em cima e em baixo.
        background|O fundo: uma cor, uma imagem ou um drawable.
        foreground|Desenhado por cima do conteúdo. Serve, por exemplo, para o efeito de toque.
        visibility|visible mostra, invisible esconde mas guarda o lugar, gone esconde e liberta o espaço.
        alpha|A transparência, de 0 (não se vê) a 1 (opaca).
        elevation|A altura a que a vista está, em dp. Dá-lhe sombra e decide qual fica por cima.
        contentDescription|O que o leitor de ecrã diz. É preciso nas imagens e nos botões sem texto.
        importantForAccessibility|Se o leitor de ecrã dá por esta vista. Usa no numa imagem só decorativa.
        onClick|A função da Activity que corre ao tocar. Tem de receber um View.
        clickable|Se a vista reage ao toque.
        focusable|Se a vista pode receber o foco do teclado.
        enabled|Se a vista está ativa. Desativada, fica esbatida e não responde.
        text|O texto mostrado. De preferência um @string, para se poder traduzir.
        textSize|O tamanho da letra. Usa sp, para respeitar o tamanho escolhido nas definições do telemóvel.
        textColor|A cor do texto.
        textStyle|Negrito, itálico ou normal. Juntam-se com |.
        textAlignment|O alinhamento do texto dentro da vista.
        textAllCaps|Mostra o texto todo em maiúsculas.
        textAppearance|Um estilo com o tamanho, a cor e o tipo de letra do texto.
        fontFamily|O tipo de letra: um do sistema, como sans-serif-medium, ou um @font do projeto.
        lineSpacingExtra|Espaço a mais entre as linhas do texto.
        maxLines|O número máximo de linhas. O que não couber é cortado: vê também ellipsize.
        minLines|O número mínimo de linhas, mesmo com pouco texto.
        ellipsize|Onde aparecem as reticências quando o texto não cabe. Precisa de maxLines.
        hint|O texto que aparece enquanto o campo está vazio.
        inputType|O que se escreve no campo. Decide o teclado que abre, as correções e se o texto fica escondido.
        imeOptions|O botão de ação do teclado: seguinte, concluir, procurar, enviar.
        src|A imagem a mostrar.
        scaleType|Como a imagem se ajusta à vista: centerCrop enche e corta, fitCenter mostra-a inteira.
        adjustViewBounds|Muda o tamanho da vista para manter as proporções da imagem.
        tint|Pinta a imagem com uma cor.
        style|O estilo com os valores desta vista. O que escreveres aqui no elemento tem prioridade.
        theme|O tema usado nesta vista e no que está lá dentro.
        name|O nome da classe, da permissão ou da ação, conforme o elemento.
        label|O nome que as pessoas veem, no ecrã inicial e nos títulos.
        icon|O ícone da app ou do elemento.
        roundIcon|O ícone usado nos telemóveis com ícones redondos.
        exported|Se outras apps podem abrir isto. Desde o Android 12 é obrigatório quando há um intent-filter.
        launchMode|Se ao abrir de novo se cria outra cópia do ecrã ou se reaproveita a que existe.
        screenOrientation|Prende o ecrã ao alto ou ao baixo.
        windowSoftInputMode|O que acontece ao ecrã quando o teclado abre: encolhe (adjustResize) ou sobe (adjustPan).
        configChanges|As mudanças que a Activity trata sozinha, sem ser recriada.
        allowBackup|Se os dados da app entram na cópia de segurança do Android.
        supportsRtl|Se a app se adapta a línguas escritas da direita para a esquerda.
        usesCleartextTraffic|Se a app pode usar http:// sem cifra. Por omissão não pode, desde o Android 9.
        state_pressed|Usado enquanto se carrega na vista.
        state_checked|Usado quando a vista está marcada.
        state_enabled|Usado quando a vista está ativa, ou com false quando está desativada.
        state_selected|Usado quando a vista está escolhida.
        state_focused|Usado quando a vista tem o foco.
        color|A cor.
        radius|O raio dos cantos redondos.
        pathData|O desenho, com os comandos do atributo d de um SVG.
        viewportWidth|A largura da grelha onde o pathData foi desenhado. O tamanho no ecrã é o de width.
        viewportHeight|A altura da grelha onde o pathData foi desenhado. O tamanho no ecrã é o de height.
        fillColor|A cor que enche o desenho.
        duration|Quanto tempo dura, em milissegundos.
        title|O título mostrado.
        showAsAction|Se o item aparece na barra ou no menu dos três pontos.
        layout_below|Num RelativeLayout, fica por baixo da vista indicada.
        layout_above|Num RelativeLayout, fica por cima da vista indicada.
        layout_centerInParent|Num RelativeLayout, fica no centro do pai.
    """.trimIndent().lines().associate { it.substringBefore('|') to it.substringAfter('|') }

    fun get(attr: String): String? = PT[attr]
    val names get() = PT.keys
}
