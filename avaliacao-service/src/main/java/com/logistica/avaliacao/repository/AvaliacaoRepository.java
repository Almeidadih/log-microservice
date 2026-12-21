package com.logistica.avaliacao.repository;

import com.logistica.avaliacao.domain.Avaliacao;
import com.logistica.avaliacao.domain.AvaliacaoId;
import com.logistica.avaliacao.domain.ColetaProjetada;
import org.springframework.data.repository.reactive.ReactiveCrudRepository;
import reactor.core.publisher.Mono;

import java.util.Optional;

public interface AvaliacaoRepository extends ReactiveCrudRepository<ColetaProjetada, AvaliacaoId> {



}
