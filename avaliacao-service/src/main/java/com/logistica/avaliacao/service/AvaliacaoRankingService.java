package com.logistica.avaliacao.service;


import com.logistica.avaliacao.domain.Avaliacao;
import com.logistica.avaliacao.exception.AvaliacaoDuplicadaException;
import com.logistica.avaliacao.messaging.RankingEventPublisher;
import com.logistica.avaliacao.repository.AvaliacaoRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Ponto único onde uma Avaliacao (seja MANUAL, vinda da API, seja
 * AUTOMATICA, vinda do evento de entrega concluída) é persistida e o
 * ranking agregado é atualizado. Extraído do AvaliacaoService original para
 * ser reaproveitado também pelo EntregaProcessamentoListener — as duas
 * origens de avaliação passam pelo mesmo caminho a partir daqui, então a
 * garantia (mesma transação, update atômico, evento publicado depois) vale
 * igual para as duas.
 */
@Service
public class AvaliacaoRankingService {

    private static final Logger log = LoggerFactory.getLogger(AvaliacaoRankingService.class);

    private final AvaliacaoRepository  avaliacaoRepository;
    private final DatabaseClient databaseClient;
    private final RankingEventPublisher rankingEventPublisher;
    private final TransactionalOperator transactionalOperator;



    public AvaliacaoRankingService(AvaliacaoRepository avaliacaoRepository,
                                   DatabaseClient databaseClient,
                                   RankingEventPublisher rankingEventPublisher,
                                   TransactionalOperator transactionalOperator, Avaliacao avaliacao) {
                   this.avaliacaoRepository = avaliacaoRepository;
                   this.databaseClient = databaseClient;
                   this.rankingEventPublisher = rankingEventPublisher;
                   this.transactionalOperator = transactionalOperator;

    }

    /**
     * Se avaliacaoRepository.save() violar a constraint UNIQUE(coleta_id) —
     * ou seja, essa coleta já tinha sido avaliada antes — o Spring Data
     * R2DBC traduz o erro do driver Postgres para uma subclasse de
     * org.springframework.dao.DataIntegrityViolationException. Capturamos
     * a superclasse (em vez da mais específica DuplicateKeyException) de
     * propósito: a tradução de exceções no R2DBC ainda é menos madura e
     * padronizada do que no mundo JDBC, então não dá pra garantir 100% que
     * todo driver mapeia violação de UNIQUE exatamente para
     * DuplicateKeyException — mas DataIntegrityViolationException é a
     * superclasse garantida para qualquer violação de constraint. Como esta
     * é a única constraint que pode ser violada neste INSERT específico,
     * capturar a superclasse aqui é seguro e não esconde outros tipos de erro.
     */
    public Mono<Avaliacao> salvar(Avaliacao avaliacao) {
        Mono<RankingAtualizado> transacao = avaliacaoRepository.save(avaliacao)
                .onErrorMap(DataIntegrityViolationException.class,
                        ex -> new AvaliacaoDuplicadaException(avaliacao.getColetaId()))
                .then(atualizarRankingRetornando(avaliacao.getTransportadoraId().value(), avaliacao.getCidade(),
                        avaliacao.getUf(), avaliacao.getNotaQualidade(), avaliacao.getNotaAgilidade()))
                .as(transactionalOperator::transactional);

        return transacao.flatMap(ranking -> {
            log.info("Avaliação {} registrada para {}: qualidade={} agilidade={} (média região: {}/{})",
                    avaliacao.getOrigem(), avaliacao.getTransportadoraId(), avaliacao.getNotaQualidade(),
                    avaliacao.getNotaAgilidade(), ranking.notaQualidade(), ranking.notaAgilidade());

            return rankingEventPublisher.publisher(avaliacao.getTransportadoraId(), avaliacao.getCidade(),
                            avaliacao.getUf(), ranking.notaQualidade(), ranking.notaAgilidade(), ranking.contagem())
                    .thenReturn(avaliacao);
        });
    }

    /**
     * UPDATE atômico: soma += nota, contagem += 1 — nunca um
     * "SELECT AVG(...) FROM avaliacao" recalculando tudo do zero. Resolve a
     * preocupação de performance de recalcular por região a cada evento:
     * isso é O(1), sempre, não importa quantas avaliações já existem.
     */
    private Mono<RankingAtualizado> atualizarRankingRetornando(UUID transportadoraId, String cidade, String uf,
                                                               int notaQualidade, int notaAgilidade) {
        return databaseClient.sql("""
                        INSERT INTO regiao_ranking (transportadora_id, cidade, uf, soma_qualidade, soma_agilidade, contagem)
                        VALUES (:transportadoraId, :cidade, :uf, :notaQualidade, :notaAgilidade, 1)
                        ON CONFLICT (transportadora_id, cidade, uf) DO UPDATE
                            SET soma_qualidade = regiao_ranking.soma_qualidade + EXCLUDED.soma_qualidade,
                                soma_agilidade = regiao_ranking.soma_agilidade + EXCLUDED.soma_agilidade,
                                contagem = regiao_ranking.contagem + EXCLUDED.contagem
                        RETURNING soma_qualidade, soma_agilidade, contagem
                        """)
                .bind("transportadoraId", transportadoraId)
                .bind("cidade", cidade)
                .bind("uf", uf)
                .bind("notaQualidade", notaQualidade)
                .bind("notaAgilidade", notaAgilidade)
                .map((row, meta) -> {
                    long somaQualidade = row.get("soma_qualidade", Long.class);
                    long somaAgilidade = row.get("soma_agilidade", Long.class);
                    long contagem = row.get("contagem", Long.class);
                    return new RankingAtualizado(
                            arredondar(somaQualidade, contagem),
                            arredondar(somaAgilidade, contagem),
                            contagem);
                })
                .one();
    }


    private double arredondar(long soma, long contagem) {
        return contagem == 0 ? 0 : Math.round((soma / (double) contagem) * 100.0) / 100.0;
    }
    private record RankingAtualizado(double notaQualidade,
                                     double notaAgilidade,
                                     long contagem) {}
}
