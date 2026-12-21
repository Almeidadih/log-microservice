package com.logistica.avaliacao.service;

import com.logistica.avaliacao.domain.RegiaoRanking;
import com.logistica.avaliacao.repository.RegiaoRankingRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.Comparator;

@Service
public class RankingService {

    private final RegiaoRankingRepository regiaoRankingRepository;

    public RankingService(RegiaoRankingRepository regiaoRankingRepository) {
        this.regiaoRankingRepository = regiaoRankingRepository;
    }

    /**
     * Lista o ranking geral, da transportadora com melhor nota de qualidade
     * média para a pior. O critério de desempate é a nota de agilidade.
     * O volume de linhas aqui é uma por transportadora+região — pequeno o
     * bastante para ordenar em memória sem problema.
     */

    public Flux<RegiaoRanking> listarRankingGeral(){
        return regiaoRankingRepository.findAll()
                .sort(Comparator.comparingDouble(RegiaoRanking::getNotaQualidadeMedia)
                        .thenComparingDouble(RegiaoRanking::getNotaAgilidadeMedia)
                        .reversed());
    }
    public Flux<RegiaoRanking> listarRankingPorRegiao(String cidade , String uf) {
        return listarRankingGeral()
                .filter(r -> r.getCidade().equalsIgnoreCase(cidade) && r.getUf().equalsIgnoreCase(uf));
    }
}
