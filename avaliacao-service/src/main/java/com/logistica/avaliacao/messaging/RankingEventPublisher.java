package com.logistica.avaliacao.messaging;

import com.logistica.avaliacao.domain.TransportadoraId;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.kafka.sender.KafkaSender;
import reactor.kafka.sender.SenderRecord;

/**
 * Publica no Kafka toda vez que o ranking de uma transportadora/região muda.
 * Repare que este publisher NÃO usa outbox transacional, diferente do
 * fiscal-service e do logistica-service. É uma escolha deliberada, não um
 * descuido: a "fonte da verdade" aqui continua sendo a tabela
 * regiao_ranking no Postgres — se este evento se perder (o serviço cair
 * bem nesse instante, por exemplo), a PRÓXIMA avaliação enviada para a
 * mesma transportadora/região vai publicar o total já atualizado de novo.
 * O evento serve só para o dashboard-gateway atualizar a tela em tempo
 * real — perder um "frame" intermediário não é grave, porque o próximo
 * evento (ou uma consulta via REST) corrige o valor mostrado. Já um evento
 * de negócio como "nota fiscal registrada" não pode se perder de jeito
 * nenhum — daí a diferença de tratamento.
 */
@Component
public class RankingEventPublisher {

    private static final Logger  log =  LoggerFactory.getLogger(RankingEventPublisher.class);
    private static final String TOPICO = "avaliacao.ranking.eventos";

    private final KafkaSender<String, String> kafkaSender;

    public RankingEventPublisher(KafkaSender<String, String> kafkaSender) {
        this.kafkaSender = kafkaSender;
    }

    public Mono<Void> publisher(TransportadoraId  transportadoraId, String cidade , String uf,
                                double notaQualidadeMedia , double notaAgilidadeMedia , long totalAvaliacoes ){
        String chave = transportadoraId + ":" + cidade + ":" + uf;
        String payload = """
                {"transportadoraId":"%s","cidade":"%s","uf":"%s","notaQualidade":"%s","notaAgilidade":"%s","totalAvaliacoes":"%d"}"""
                .formatted(transportadoraId, cidade, uf, notaAgilidadeMedia, notaQualidadeMedia, totalAvaliacoes);

        SenderRecord<String, String, Void> record = SenderRecord.create(
                new ProducerRecord<>(TOPICO, chave, payload),null);

        return kafkaSender.send(Mono.just(record))
                .next()
                .doOnSuccess(v -> log.debug("Ranking de {} publicado: qualidade={} agilidade={}",
                        chave, notaQualidadeMedia , notaAgilidadeMedia))
                .onErrorResume(erro -> {
                    log.warn("Falha ao publicar atualização de ranking para {} (não crítico): {}", chave, erro.getMessage());
                    return Mono.empty();
                })
                .then();

    }

}
