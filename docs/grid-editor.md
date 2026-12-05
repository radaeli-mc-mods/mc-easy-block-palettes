# Grid, travas e filtros por tipo — decisões implementadas

O editor usa cards escuros neutros, com item ampliado, nome, até cinco amostras e
estado da trava. O grid mantém a ordem das posições, entre duas e oito; usa até
quatro colunas, limitadas a três quando há cinco ou seis posições, com redução
responsiva e rolagem vertical. Os cards têm largura mínima de 144 pixels GUI
quando a janela comporta esse tamanho. Cinco posições continuam sendo o padrão.

Selecionar um card mantém o conteúdo e abre a edição no painel lateral, ou em
modal abaixo de 720 pixels GUI. O painel reúne referências pela mão/alvo, busca,
alternativas, seletor de cor, regeneração individual e limpar.

## Travas

- **Livre / Free:** permite substituir o bloco ao gerar.
- **Bloco / Block:** mantém exatamente o bloco e a posição.
- **Cor / Color:** mantém o alvo RGB, permitindo substituir o bloco.

O cadeado no card alterna bloco/livre; quando a cor está travada, passa para bloco.
As amostras ativam a trava de cor. O alvo livre aparece separadamente das cores
extraídas, e o tooltip das amostras mostra hexadecimal e porcentagem.
O seletor livre aplica somente após confirmação; cancelar mantém o estado.
A regeneração individual fica indisponível para blocos travados. A operação de
nova paleta aleatória reinicia as referências e travas, conforme indicado no controle.

## Harmonias, variação e prioridade

A linha de opções (com rolagem horizontal) reúne harmonia, variação, prioridade e
quantidade de posições. Detalhes e decisões estão em [harmony-plan.md](harmony-plan.md).

- **Harmonias:** Similar, Monocromática, Análoga, Complementar, Split complementar,
  Triádica, Tetrádica e Quadrada. Os polos giram o matiz no círculo HSL, preservando
  saturação e luminosidade; a cor base recebe o dobro de posições, e posições extras
  viram tons mais escuros/claros do próprio polo.
- **Variação:** *Strict* mira exatamente os polos e escolhe o melhor bloco; com uma
  trava, a paleta não depende do sorteio. *Free* desvia cada alvo (luminosidade,
  saturação e matiz) e sorteia entre os melhores candidatos.
- **Prioridade:** *Balanced* compara a textura inteira; *Predominant* compara a cor
  dominante; *Contains* aceita qualquer cor que cubra pelo menos 12% da textura.
  Também vale para as alternativas de uma posição com cor travada.
- **Âncoras:** a primeira trava define a base; as demais ocupam o alvo mais próximo.
- **Alvo no card:** após gerar, cada posição livre mostra a cor procurada; clicar
  trava essa cor. Os alvos somem quando o rascunho é editado.

Rascunhos antigos abrem como *Free* e *Balanced*.

## Tipos e filtros

Seleção independente: blocos inteiros, lajes, escadas, cercas, portões de cerca,
muros, portas, alçapões, painéis/grades e outros. Os atalhos são aditivos:
lajes + escadas; cercas + portões + muros. Há ações todos, nenhum e só inteiros,
com contagens de elegíveis e total permitido. Aplicar e cancelar incluem também
namespace e IDs ignorados, sem geração automática.

Novos rascunhos começam só com blocos inteiros. Rascunhos antigos continuam com
todos os tipos. Nenhum significa nenhum candidato. Referências existentes são
preservadas ao aplicar filtros; as travadas continuam sendo âncoras fora do filtro,
com aviso. Referências ausentes ou inelegíveis ainda precisam ser corrigidas.

A classificação usa formas vanilla e subclasses, depois a forma cúbica completa
do estado padrão com volume de colisão não vazio, sem mundo ativo, e finalmente outros.
Essa distinção impede que plantas com caixa de seleção cúbica entrem em inteiros. Falhas têm diagnóstico.
O cache de índice migra por reconstrução; filtros não reanalisam texturas.

## R-UI Lib

Todos os componentes genéricos e alterações em componentes existentes foram feitos
diretamente na R-UI Lib 0.7.0. O consumidor apenas compõe a tela e as regras da
paleta. A biblioteca continua separada e obrigatória, com JAR e SHA-256 fixados.
Os exemplos compartilhados e a aceitação em Forge/NeoForge acompanham as APIs.

Coleções, reordenação e desfazer/refazer continuam fora deste ajuste.
