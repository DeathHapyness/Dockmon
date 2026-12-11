# Grade de álbuns na tela de Música

## Intenção
Na tela de Música, puxar para cima abre uma grade com os álbuns que o dono ouviu há pouco, como a página inicial do Spotify. Tocar num álbum toca no Spotify do PC. Serve para escolher o que ouvir sem pegar o app do Spotify.

## Objetivos / não-objetivos
- Objetivo: grade de capas, abre com gesto, toque toca o álbum.
- Não-objetivo: busca, playlists, fila, "mais ouvidos" de longo prazo, volume na tela (os botões físicos já cobrem).
- Anti-objetivo: atrapalhar o deslize horizontal entre telas, ou deixar o celular lento (Moto C Plus, tela pequena, pouca memória).

## Abordagens consideradas
1. **Tocados recentemente** (`me/player/recently-played`). Escolhida: é o que mais parece a grade inicial do Spotify e pede só um escopo novo.
2. Álbuns das top músicas (`me/top/tracks`): mais estável, mas inclui coisas que a pessoa já não ouve.
3. Mistura das duas: grade mais cheia, porém mais código e dois escopos. Fica como evolução se a grade ficar curta.

## Decisões do dono
- Formato: grade de álbuns.
- Fonte: tocados recentemente.
- Refazer o login uma vez é aceitável.

## Como funciona
- **Escopo novo:** `user-read-recently-played` em `Pkce.SCOPES`. Quem já tem token precisa logar de novo; sem o escopo a API responde 403 e a grade mostra "refaça o login".
- **Dados:** `GET me/player/recently-played?limit=50`. Agrupa pela `track.album` (uri, nome, capa), tira repetidos mantendo a ordem mais recente primeiro. Parser novo em `SpotifyParser`, com teste.
- **Tocar:** `PUT me/player/play` com `{"context_uri": "<uri do álbum>"}`, em `SpotifyApi.playAlbum()`. Erros reaproveitam `SpotifyParser.control` (404 → "sem dispositivo").
- **Gesto:** arrasto vertical para cima na `MusicView` abre a grade (painel que sobe por cima da tela, ocupa a tela toda). Arrasto para baixo no topo da grade, ou tocar num álbum, fecha. O `PagerLayout` só intercepta arrasto horizontal, então não há conflito.
- **Grade:** colunas calculadas pela largura (~140 dp cada, entre 3 e 6; 4 no Moto C Plus, que fica na horizontal), rolável, até ~20 álbuns. Mostra só capa e, embaixo, o nome do álbum em uma linha. Capas baixadas sob demanda numa cache pequena (as de 300 px da API, reduzidas), nunca todas de uma vez.
- **Quando carrega:** ao abrir a grade, não no polling de 3 s (a lista é lida de novo a cada abertura).
- **Inatividade:** a grade conta como toque, e a volta automática ao Clanker em 60 s continua valendo.

## Minhas escolhas (corrija se quiser diferente)
- colunas pela largura da tela (a tela é horizontal; 3 colunas deixavam as capas enormes), só capa + nome (sem artista), no máximo ~20 álbuns.
- Álbum de single ou EP também entra, tocado como álbum.
- Se a pessoa ouviu pela playlist, mostra o álbum da faixa, não a playlist.
- Tocar um álbum fecha a grade e volta para a tela de Música.

## Fica para quem constrói
Medidas exatas, animação do painel, cache das capas, textos de erro.
