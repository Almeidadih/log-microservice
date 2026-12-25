package com.logistica.avaliacao.messaging;

import com.logistica.avaliacao.config.RabbitMqConfig;
import com.logistica.avaliacao.domain.Avaliacao;
import com.logistica.avaliacao.domain.ColetaId;
import com.logistica.avaliacao.domain.ColetaProjetada;
import com.logistica.avaliacao.exception.AvaliacaoDuplicadaException;
import com.logistica.avaliacao.exception.ColetaDesconhecidaException;
import com.logistica.avaliacao.repository.ColetaProjetadaRepository;
import com.logistica.avaliacao.service.AvaliacaoRankingService;
import com.rabbitmq.client.MessageProperties;
import org.apache.kafka.common.protocol.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * Consome a fila avaliacao.entrega.processamento (alimentada pela
 * EntregaKafkaConsumer) e faz o trabalho de verdade:
 *
 *  1) valida que a coleta é conhecida (a projeção local precisa já ter
 *     recebido o COLETA_REGISTRADA correspondente);
 *  2) calcula a nota de agilidade automaticamente, com base no tempo entre
 *     coletadaEm e entregueEm;
 *  3) registra uma Avaliacao de origem AUTOMATICA, reaproveitando o mesmo
 *     AvaliacaoRankingService usado pelo fluxo manual da API.
 *
 * Se a coleta ainda não é conhecida — um caso esperado de corrida, já que
 * o evento de entrega pode, em teoria, ser processado antes do evento de
 * coleta — a mensagem NÃO é descartada nem fica travando esta fila: ela é
 * republicada na fila de retry (avaliacao.entrega.retry), que a devolve
 * automaticamente aqui depois de alguns segundos (ver RabbitMqConfig). Após
 * MAX_TENTATIVAS, a mensagem vai para a fila de mortos para inspeção
 * manual, em vez de ficar tentando para sempre.
 */
@Component
public class EntregaProcessamentoListener {

    private static final Logger log = LoggerFactory.getLogger(EntregaProcessamentoListener.class);

    private final ColetaProjetadaRepository coletaProjetadaRepository;
    private final AvaliacaoRankingService avaliacaoRankingService;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;

    public EntregaProcessamentoListener(ColetaProjetadaRepository coletaProjetadaRepository,
                                        AvaliacaoRankingService avaliacaoRankingService,
                                        RabbitTemplate rabbitTemplate,
                                        ObjectMapper objectMapper) {
        this.coletaProjetadaRepository = coletaProjetadaRepository;
        this.avaliacaoRankingService = avaliacaoRankingService;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
    }

    @RabbitListener(queues = RabbitMqConfig.FILA_PROCESSAMENTO)
    public void processar(Message message) {
        // .block() é usado abaixo de propósito: diferente dos WebFlux
        // controllers/handlers, o @RabbitListener já roda numa thread de
        // consumidor dedicada (não é uma thread de event loop compartilhada
        // como as do Netty) — bloquear aqui não trava outras requisições.
        String payloadJson = new String(message.getBody(), StandardCharsets.UTF_8);
        int tentativas = lerTentativas(message);

        try {
            EntregaEventPayload payload = objectMapper.readValue(payloadJson, EntregaEventPayload.class);
            ColetaId coletaId = ColetaId.de(payload.coletaId());

            ColetaProjetada coleta = coletaProjetadaRepository.findById(coletaId)
                    .switchIfEmpty(Mono.error(new ColetaDesconhecidaException(coletaId)))
                    .block();

            int notaAgilidade = com.logistica.avaliacao.service.EscalaAgilidade.calcularNota(coleta.getColetadaEm(),
                    OffsetDateTime.parse(payload.entregueEm()));

            Avaliacao avaliacao = Avaliacao.registrarAutomatica(coleta, notaAgilidade);
            avaliacaoRankingService.salvar(avaliacao).block();

            log.info("Avaliação automática registrada para coleta {}: agilidade={} (tentativa {})",
                    coletaId, notaAgilidade, tentativas + 1);

        } catch (ColetaDesconhecidaException ex) {
            log.warn("Coleta ainda desconhecida ao processar entrega (tentativa {}): {}", tentativas + 1, ex.getMessage());
            reencaminharOuDesistir(payloadJson, tentativas);
        } catch (AvaliacaoDuplicadaException ex) {
            // Idempotência em ação: isso significa que esta mensagem já foi
            // processada com sucesso antes (uma redelivery do RabbitMQ, por
            // exemplo — ver Javadoc da classe). O UNIQUE(coleta_id) no banco
            // é quem realmente garante que não duplicamos a avaliação; aqui
            // só reconhecemos isso como "nada a fazer" e confirmamos a
            // mensagem normalmente, SEM mandar para retry nem para mortos.
            log.info("Entrega já tinha sido avaliada anteriormente (mensagem duplicada, ignorando): {}", ex.getMessage());
        } catch (Exception ex) {
            log.error("Falha inesperada ao processar entrega (tentativa {})", tentativas + 1, ex);
            reencaminharOuDesistir(payloadJson, tentativas);
        }
    }

    private void reencaminharOuDesistir(String payloadJson, int tentativas) {
        if (tentativas + 1 >= RabbitMqConfig.MAX_TENTATIVAS) {
            log.error("Entrega excedeu {} tentativas, movendo para a fila de mortos: {}",
                    RabbitMqConfig.MAX_TENTATIVAS, payloadJson);
            rabbitTemplate.convertAndSend(RabbitMqConfig.FILA_MORTOS, payloadJson);
            return;
        }

        rabbitTemplate.convertAndSend(RabbitMqConfig.FILA_RETRY, payloadJson, mensagem -> {
            mensagem.getMessageProperties().setHeader(RabbitMqConfig.HEADER_TENTATIVAS, tentativas + 1);
            return mensagem;
        });
    }

    private int lerTentativas(Message message) {
        MessageProperties props = message.getMessageProperties();
        return Optional.ofNullable(props.getHeader(RabbitMqConfig.HEADER_TENTATIVAS))
                .map(valor -> ((Number) valor).intValue())
                .orElse(0);
    }
}
