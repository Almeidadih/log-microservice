package com.logistica.avaliacao.service;

import com.logistica.avaliacao.domain.Avaliacao;
import com.logistica.avaliacao.domain.ColetaId;
import com.logistica.avaliacao.exception.ColetaDesconhecidaException;
import com.logistica.avaliacao.repository.ColetaProjetadaRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

@Service
public class AvaliacaoService {

    private final ColetaProjetadaRepository coletaProjetadaRepository;
    private final AvaliacaoRankingService avaliacaoRankingService;

    public AvaliacaoService(ColetaProjetadaRepository coletaProjetadaRepository,
                            AvaliacaoRankingService avaliacaoRankingService) {
        this.coletaProjetadaRepository = coletaProjetadaRepository;
        this.avaliacaoRankingService = avaliacaoRankingService;
    }

    /**
     * Registra uma avaliação MANUAL (nota de qualidade e agilidade, 1 a 5,
     * vinda de fora — ex: pesquisa de satisfação com o cliente) para uma
     * coleta já conhecida. A persistência + atualização do ranking +
     * publicação do evento ficam por conta do AvaliacaoRankingService,
     * compartilhado com o fluxo automático (ver EntregaProcessamentoListener).
     */
    public Mono<Avaliacao> registrar(ColetaId coletaId, int notaQualidade, int notaAgilidade) {
        return coletaProjetadaRepository.findById(coletaId)
                .switchIfEmpty(Mono.error(new ColetaDesconhecidaException(coletaId)))
                .map(coleta -> Avaliacao.registrarManual(coleta, notaQualidade, notaAgilidade ))
                .flatMap(avaliacaoRankingService::salvar);

    }
}
