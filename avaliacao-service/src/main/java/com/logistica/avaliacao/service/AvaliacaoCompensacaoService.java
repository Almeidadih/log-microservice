package com.logistica.avaliacao.service;

import com.logistica.avaliacao.domain.ColetaId;
import com.logistica.avaliacao.messaging.RankingEventPublisher;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

import java.util.UUID;

import static reactor.netty.http.HttpConnectionLiveness.log;

/**
 * Reage ao cancelamento de uma coleta (evento COLETA_CANCELADA, publicado
 * pelo logistica-service em reação ao cancelamento de uma nota fiscal) —
 * é o último elo dessa cadeia de compensação que atravessa três serviços.
 *
 * O que precisa acontecer aqui NÃO é só "apagar a avaliação". Se a coleta
 * já tinha uma avaliação, aquela nota já foi somada em regiao_ranking
 * (soma_qualidade, soma_agilidade, contagem) — apagar só a linha de
 * avaliacao e esquecer do ranking deixaria o agregado com um número
 * fantasma, contando uma nota que não deveria mais existir. A compensação
 * de verdade precisa desfazer os DOIS efeitos: marcar a avaliação como
 * cancelada E subtrair a nota do agregado.
 */
@Service
public class AvaliacaoCompensacaoService {

    private final DatabaseClient databaseClient;
    private final RankingEventPublisher rankingEventPublisher;
    private final TransactionalOperator transactionalOperator;

    public AvaliacaoCompensacaoService(DatabaseClient databaseClient, RankingEventPublisher rankingEventPublisher, TransactionalOperator transactionalOperator) {
        this.databaseClient = databaseClient;
        this.rankingEventPublisher = rankingEventPublisher;
        this.transactionalOperator = transactionalOperator;
    }

    public Mono<Void> compensar(ColetaId coletaId) {
        return marcarAvaliacaoComoCancelada(coletaId)
                .flatMap(avaliacaoCancelada -> subtrairDoRanking(avaliacaoCancelada)
                        .as(transactionalOperator::transactional)
                        .flatMap(ranking -> {
                            log.info("Compensação aplicada: avaliação da coleta {} cancelada, "
                                            + "ranking da transportadora {} atualizado (nova média: {}/{})",
                                    coletaId, avaliacaoCancelada.transportadoraId(),
                                    ranking.notaQualidadeMedia(), ranking.notaAgilidadeMedia());

                            return rankingEventPublisher.publisher(
                                    new com.logistica.avaliacao.domain.TransportadoraId(avaliacaoCancelada.transportadoraId()),
                                    avaliacaoCancelada.cidade(), avaliacaoCancelada.uf(),
                                    ranking.notaQualidadeMedia(), ranking.notaAgilidadeMedia(), ranking.contagem());
                        }))
                // Cai aqui em dois casos, e os dois são "nada a fazer": (1)
                // nunca existiu avaliação para essa coleta (a entrega nunca
                // foi concluída, por exemplo); ou (2) já tinha sido
                // compensada antes (mensagem duplicada) — o UPDATE ... WHERE
                // cancelada_em IS NULL não encontrou nenhuma linha pra
                // atualizar nos dois casos, e o Mono correspondente vem
                // vazio (Reactor não permite representar "nada" como null
                // dentro do fluxo — Mono.empty() é o jeito certo disso).
                .switchIfEmpty(Mono.fromRunnable(() ->
                        log.info("Nenhuma avaliação ativa encontrada para a coleta {} — nada a compensar", coletaId)))
                .then();
    }

    /**
     * UPDATE atômico com guarda de idempotência: só marca como cancelada
     * (e só retorna os dados dela) se cancelada_em ainda for NULL. Se a
     * mesma mensagem de cancelamento chegar duas vezes (redelivery do
     * Kafka), a segunda vez não encontra nenhuma linha pra atualizar —
     * RETURNING não devolve nada, e sabemos que não há nada a compensar de
     * novo. É o mesmo princípio do UNIQUE(coleta_id) que já usamos contra
     * avaliações duplicadas, só que aqui a guarda é uma condição no UPDATE
     * em vez de uma constraint de INSERT.
     */
    private Mono<AvaliacaoParaCompesar> marcarAvaliacaoComoCancelada(ColetaId coletaId) {
        return databaseClient.sql("""
                        UPDATE avaliacao
                        SET cancelada_em = now()
                        WHERE coleta_id = :coletaId AND cancelada_em IS NULL
                        RETURNING transportadora_id, cidade, uf, nota_qualidade, nota_agilidade
                        """)
                .bind("coletaId", coletaId.value())
                .map((row, meta) -> new AvaliacaoParaCompesar(
                        row.get("transportadora_id", UUID.class),
                        row.get("cidade", String.class),
                        row.get("uf", String.class),
                        row.get("nota_qualidade", Integer.class),
                        row.get("nota_agilidade", Integer.class)))
                .one();
        // Nota: .one() do Spring Data R2DBC já retorna Mono vazio (sem
        // erro) quando o UPDATE ... RETURNING não afeta nenhuma linha —
        // não precisamos (e não queremos) de um onErrorResume aqui. Se
        // capturássemos QUALQUER erro e virássemos "nada a compensar", uma
        // falha real de banco (conexão caindo, por exemplo) seria mascarada
        // como sucesso silencioso — pior do que deixar o erro estourar e o
        // Kafka reentregar a mensagem depois.
    }


    private Mono<RankingAtualizado> subtrairDoRanking(AvaliacaoParaCompesar avaliacao ){
        return databaseClient.sql("""
                UPDATE regiao_ranking
                SET  soma_qualidade = soma_qualidade - :notaQualidade,
                     soma_agilidade = soma_agilidade - :notaAgilidade,
                         contagem = contagem - 1
                        WHERE transportadora_id = :transportadoraId AND cidade = :cidade AND uf = :uf
                        RETURNING soma_qualidade, soma_agilidade, contagem
                """)
                .bind("transportadoraId" , avaliacao.transportadoraId)
                .bind("cidade", avaliacao.cidade)
                .bind("uf",avaliacao.uf)
                .bind("notaQualidade" , avaliacao.notaQualidade)
                .bind("notaAgilidade",avaliacao.notaAgilidade)
                .map((row , meta) -> {
                    long somaQualidade = row.get("soma_qualidade", Long.class);
                    long somaAgilidade = row.get("soma_agilidade", Long.class);
                    long contagem = row.get("contagem", Long.class);
                    return new RankingAtualizado(arrendondar(somaAgilidade,contagem), arrendondar(somaQualidade,contagem),contagem);
                })
                .one();
    }


    private double arrendondar(long soma , long contagem) {
        return contagem <= 0 ? 0 : Math.round((soma / ( double)contagem) * 100) / 100.0;
    }

    private record AvaliacaoParaCompesar(UUID transportadoraId,  String cidade , String uf ,
                                         int notaQualidade , int notaAgilidade) {}


    private record RankingAtualizado(double notaQualidadeMedia, double notaAgilidadeMedia, long contagem) {}
}
